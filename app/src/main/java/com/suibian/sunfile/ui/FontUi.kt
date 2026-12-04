package com.suibian.sunfile.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import com.suibian.sunfile.ui.components.SunAlertDialog as AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.suibian.sunfile.data.Fonts
import com.suibian.sunfile.data.PrefsStore
import com.suibian.sunfile.ui.theme.SunColors
import com.suibian.sunfile.ui.theme.SunShapes
import com.suibian.sunfile.util.Fmt

// ---------------- 字体 ----------------

/**
 * 首次进入应用时的字体选择。
 *
 * 两个选项都写进偏好：选系统字体后可以随时在设置里换成导入的字体，
 * 反之亦然。这个对话框只出现一次（font_asked）。
 */
@Composable
fun FontFirstRunDialog() {
    val context = LocalContext.current
    val store = remember { PrefsStore.get(context) }
    val installed = remember { Fonts.installed(context) }
    val builtin = remember { Fonts.builtin() }
    var busy by remember { mutableStateOf(false) }
    var mode by remember { mutableStateOf(store.prefs.value.fontMode) }

    // 内置字体的样张用它自己的字形渲染，选之前就能看出区别
    val builtinFamily = remember {
        builtin?.let { spec ->
            runCatching { FontFamily(Font(spec.asset, context.assets)) }.getOrNull()
        }
    }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        val result = Fonts.import(context, uri)
        busy = false
        result.onSuccess { items ->
            val first = items.first()
            mode = "CUSTOM"
            store.update {
                it.copy(
                    fontMode = "CUSTOM",
                    fontPath = first.file.absolutePath,
                    fontName = first.name,
                    fontAsked = true,
                    fontBuiltinPrompted = true
                )
            }
            Toast.makeText(context, "已启用 ${first.name}", Toast.LENGTH_SHORT).show()
        }.onFailure {
            Toast.makeText(context, it.message ?: "导入失败", Toast.LENGTH_SHORT).show()
        }
    }

    AlertDialog(
        onDismissRequest = { },
        containerColor = SunColors.Surface4,
        shape = SunShapes.Large,
        title = {
            Text("选择字体", color = SunColors.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Medium)
        },
        text = {
            Column(Modifier.heightIn(max = 450.dp).verticalScroll(rememberScrollState())) {
                Text(
                    "全站文字都会使用这里的选择，之后可以随时在「设置 → 应用字体」里更换。",
                    color = SunColors.TextSecondary,
                    fontSize = 11.5.sp,
                    lineHeight = 17.sp
                )
                Spacer(Modifier.height(14.dp))
                if (builtin != null) {
                    FontOption(
                        title = "${builtin.label}（内置）",
                        subtitle = "随应用提供，不用导入，换机也不丢",
                        sample = "Aa 文件管理",
                        sampleFont = builtinFamily,
                        selected = mode == "BUILTIN",
                        onClick = {
                            mode = "BUILTIN"
                            store.update {
                                it.copy(
                                    fontMode = "BUILTIN",
                                    fontPath = "",
                                    fontName = builtin.label,
                                    fontAsked = true,
                                    fontBuiltinPrompted = true
                                )
                            }
                        }
                    )
                    Spacer(Modifier.height(8.dp))
                }
                FontOption(
                    title = "系统字体",
                    subtitle = "跟随系统，最省资源，任何机型都不会缺字",
                    sample = "Aa 文件管理",
                    selected = mode == "SYSTEM",
                    onClick = {
                        mode = "SYSTEM"
                        store.update { it.copy(fontMode = "SYSTEM", fontAsked = true, fontBuiltinPrompted = true) }
                    }
                )
                Spacer(Modifier.height(8.dp))
                FontOption(
                    title = if (installed.isEmpty()) "导入我的字体" else "使用已导入字体（${installed.first().name}）",
                    subtitle = if (installed.isEmpty()) {
                        "支持 .ttf / .otf，也可以直接选一个装了字体的 .zip 压缩包"
                    } else {
                        "共 ${installed.size} 个字体，可在设置里切换"
                    },
                    sample = "Aa 文件管理",
                    selected = mode == "CUSTOM",
                    onClick = {
                        if (installed.isEmpty()) {
                            launcher.launch(arrayOf("*/*"))
                        } else {
                            val f = installed.first()
                            mode = "CUSTOM"
                            store.update {
                                it.copy(
                                    fontMode = "CUSTOM",
                                    fontPath = f.file.absolutePath,
                                    fontName = f.name,
                                    fontAsked = true,
                                    fontBuiltinPrompted = true
                                )
                            }
                        }
                    }
                )
                if (busy) {
                    Spacer(Modifier.height(8.dp))
                    Text("正在解析字体…", color = SunColors.TextTertiary, fontSize = 10.sp)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                // 「稍后再说」保持当前选择（新装默认就是内置字体），只是不再追问
                store.update { it.copy(fontAsked = true, fontBuiltinPrompted = true) }
            }) { Text("稍后再说", color = SunColors.TextSecondary, fontSize = 12.5.sp) }
        }
    )
}

@Composable
private fun FontOption(
    title: String,
    subtitle: String,
    sample: String,
    selected: Boolean,
    sampleFont: FontFamily? = null,
    onClick: () -> Unit
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(SunShapes.Medium)
            .background(if (selected) SunColors.AccentSoft else SunColors.Surface2)
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = SunColors.TextPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(2.dp))
            Text(subtitle, color = SunColors.TextTertiary, fontSize = 10.sp, lineHeight = 14.sp)
            Spacer(Modifier.height(6.dp))
            Text(sample, color = SunColors.FileName, fontSize = 15.sp, fontFamily = sampleFont)
        }
        if (selected) {
            Icon(Icons.Outlined.Check, null, tint = SunColors.Accent, modifier = Modifier.size(16.dp))
        }
    }
}


/**
 * 老用户升级到带内置字体的版本时问一次。
 *
 * 老版本里没有这个字体，所以不会自动换上；这里只问一次，
 * 无论选哪个都记下标记，之后不再打扰。
 */
@Composable
fun FontBuiltinPrompt() {
    val context = LocalContext.current
    val store = remember { PrefsStore.get(context) }
    val builtin = remember { Fonts.builtin() } ?: return

    AlertDialog(
        onDismissRequest = { store.update { it.copy(fontBuiltinPrompted = true) } },
        containerColor = SunColors.Surface4,
        shape = SunShapes.Large,
        title = { Text("已内置软萌体", color = SunColors.TextPrimary, fontSize = 16.5.sp, fontWeight = FontWeight.Medium) },
        text = {
            Column {
                Text(
                    "这个版本把「${builtin.label}」直接装进了应用，不用再导入字体文件。要现在换上吗？之后可以在「设置 → 应用字体」里随时切换。",
                    color = SunColors.TextSecondary,
                    fontSize = 12.sp,
                    lineHeight = 18.sp
                )
                Spacer(Modifier.height(14.dp))
                Text(
                    "Aa 文件管理 0123",
                    color = SunColors.FileName,
                    fontSize = 19.sp,
                    fontFamily = remember {
                        runCatching { FontFamily(Font(builtin.asset, context.assets)) }.getOrNull()
                    }
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                store.update {
                    it.copy(
                        fontMode = "BUILTIN",
                        fontPath = "",
                        fontName = builtin.label,
                        fontBuiltinPrompted = true
                    )
                }
            }) { Text("使用软萌体", color = SunColors.Accent, fontSize = 13.sp, fontWeight = FontWeight.Medium) }
        },
        dismissButton = {
            TextButton(onClick = { store.update { it.copy(fontBuiltinPrompted = true) } }) {
                Text("保持系统字体", color = SunColors.TextSecondary, fontSize = 13.sp)
            }
        }
    )
}

/**
 * 设置里的字体面板：系统字体 / 已导入字体二选一，支持继续导入与删除。
 */
@Composable
fun FontPickerDialog(
    currentPath: String,
    currentMode: String,
    onDismiss: () -> Unit,
    onApply: ((com.suibian.sunfile.data.AppPrefs) -> com.suibian.sunfile.data.AppPrefs) -> Unit
) {
    val context = LocalContext.current
    var fonts by remember { mutableStateOf(Fonts.installed(context)) }
    var note by remember { mutableStateOf("") }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        Fonts.import(context, uri)
            .onSuccess { items ->
                fonts = Fonts.installed(context)
                val first = items.first()
                onApply {
                    it.copy(
                        fontMode = "CUSTOM",
                        fontPath = first.file.absolutePath,
                        fontName = first.name
                    )
                }
                note = "已导入 ${items.size} 个字体"
            }
            .onFailure { note = it.message ?: "导入失败" }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SunColors.Surface4,
        shape = SunShapes.Large,
        title = { Text("应用字体", color = SunColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Medium) },
        text = {
            Column(Modifier.heightIn(max = 430.dp).verticalScroll(rememberScrollState())) {
                Fonts.builtin()?.let { b ->
                    // 设置里的字体列表只留名字：括号里的说明与下方小字都去掉，
                    // 一屏能多看两条，也不会出现「（内置）」和小字互相挤的情况。
                    FontRow(
                        title = b.label,
                        subtitle = "",
                        active = currentMode == "BUILTIN",
                        onPick = {
                            onApply { it.copy(fontMode = "BUILTIN", fontPath = "", fontName = b.label) }
                        }
                    )
                }
                FontRow(
                    title = "系统字体",
                    subtitle = "跟随系统默认字体",
                    active = currentMode != "CUSTOM" && currentMode != "BUILTIN",
                    onPick = {
                        onApply { it.copy(fontMode = "SYSTEM", fontPath = "", fontName = "") }
                    }
                )
                fonts.forEach { item ->
                    FontRow(
                        title = item.name,
                        subtitle = "${Fmt.size(item.size)} · 点击使用",
                        active = currentMode == "CUSTOM" && currentPath == item.file.absolutePath,
                        onPick = {
                            onApply {
                                it.copy(
                                    fontMode = "CUSTOM",
                                    fontPath = item.file.absolutePath,
                                    fontName = item.name
                                )
                            }
                        },
                        onDelete = {
                            if (Fonts.delete(context, item.file)) {
                                fonts = Fonts.installed(context)
                                if (currentPath == item.file.absolutePath) {
                                    onApply { it.copy(fontMode = "SYSTEM", fontPath = "", fontName = "") }
                                }
                                note = "已删除 ${item.name}"
                            } else note = "删除失败"
                        }
                    )
                }
                if (fonts.isEmpty()) {
                    Text(
                        "还没有导入字体。支持单个 .ttf / .otf，也支持一个装着字体的 .zip。",
                        color = SunColors.TextTertiary,
                        fontSize = 10.5.sp,
                        lineHeight = 15.sp,
                        modifier = Modifier.padding(vertical = 10.dp)
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "导入字体文件 / 字体压缩包",
                    color = SunColors.Accent,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(SunShapes.Small)
                        .background(SunColors.AccentSoft)
                        .clickable { launcher.launch(arrayOf("*/*")) }
                        .padding(horizontal = 10.dp, vertical = 10.dp)
                )
                if (note.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Text(note, color = SunColors.TextTertiary, fontSize = 10.sp)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("完成", color = SunColors.Accent, fontSize = 13.sp) }
        }
    )
}

@Composable
private fun FontRow(
    title: String,
    subtitle: String,
    active: Boolean,
    onPick: () -> Unit,
    onDelete: (() -> Unit)? = null
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(SunShapes.Small)
            .background(if (active) SunColors.AccentSoft else Color.Transparent)
            .clickable { onPick() }
            .padding(horizontal = 8.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                color = if (active) SunColors.Accent else SunColors.TextPrimary,
                fontSize = 13.sp,
                maxLines = 1
            )
            if (subtitle.isNotEmpty()) {
                Text(subtitle, color = SunColors.TextTertiary, fontSize = 9.5.sp, maxLines = 1)
            }
        }
        if (onDelete != null) {
            Icon(
                Icons.Outlined.Delete,
                "删除字体",
                tint = SunColors.TextTertiary,
                modifier = Modifier
                    .size(30.dp)
                    .clickable { onDelete() }
                    .padding(6.dp)
            )
        }
        if (active) {
            Icon(Icons.Outlined.Check, null, tint = SunColors.Accent, modifier = Modifier.size(16.dp))
        }
    }
}

// ---------------- 时间日期格式 ----------------

/** 时间日期格式的可选项：年、月、日、时、分、秒各一个选择框 */
private data class DateParts(
    val year: String = "yyyy",
    val month: String = "MM",
    val day: String = "dd",
    val style: String = "DASH",
    val hour: String = "HH",
    val minute: String = "mm",
    val second: String = "ss"
) {
    fun pattern(): String {
        val d = when (style) {
            "SLASH" -> "/"
            "DOT" -> "."
            "CN" -> null
            else -> "-"
        }
        val date = if (d == null) {
            "${year}年${month}月${day}日"
        } else {
            "$year$d$month$d$day"
        }
        return "$date $hour:$minute:$second"
    }

    companion object {
        fun of(pattern: String): DateParts {
            val p = pattern.ifBlank { "yyyy-MM-dd HH:mm:ss" }
            val style = when {
                p.contains("年") -> "CN"
                p.contains("/") -> "SLASH"
                p.contains(".") -> "DOT"
                else -> "DASH"
            }
            fun pick(vararg candidates: String): String? =
                candidates.firstOrNull { Regex("(^|[^A-Za-z])${Regex.escape(it)}([^A-Za-z]|$)").containsMatchIn(p) }
            return DateParts(
                year = if (p.contains("yy") && !p.contains("yyyy")) "yy" else "yyyy",
                month = if (pick("MM") != null) "MM" else "M",
                day = if (pick("dd") != null) "dd" else "d",
                style = style,
                hour = if (pick("HH") != null || p.contains("HH")) "HH" else "hh",
                minute = if (p.contains("mm")) "mm" else "",
                second = if (p.contains("ss")) "ss" else ""
            )
        }
    }
}

/**
 * 时间日期格式：六个选择框拼出一个格式串，下面实时给出预览。
 * 旧版本是让用户手写 `yyyy-MM-dd HH:mm`，一旦打错就直接崩溃/空白，
 * 这里改成不可能输错的组合方式。
 */
@Composable
fun DateFormatDialog(
    current: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var parts by remember(current) { mutableStateOf(DateParts.of(current)) }
    val pattern = parts.pattern()
    val preview = Fmt.timeAs(System.currentTimeMillis(), pattern)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SunColors.Surface4,
        shape = SunShapes.Large,
        title = {
            Column {
                Text("时间日期格式", color = SunColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(4.dp))
                Text(preview, color = SunColors.Accent, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
            }
        },
        text = {
            Column(Modifier.heightIn(max = 430.dp).verticalScroll(rememberScrollState())) {
                SelectorRow("年", parts.year, listOf("yyyy" to "2026", "yy" to "26")) {
                    parts = parts.copy(year = it)
                }
                SelectorRow("月", parts.month, listOf("MM" to "12", "M" to "12")) {
                    parts = parts.copy(month = it)
                }
                SelectorRow("日", parts.day, listOf("dd" to "03", "d" to "3")) {
                    parts = parts.copy(day = it)
                }
                SelectorRow(
                    "分隔",
                    parts.style,
                    listOf("DASH" to "2026-12-03", "SLASH" to "2026/12/03", "DOT" to "2026.12.03", "CN" to "2026年12月03日")
                ) { parts = parts.copy(style = it) }
                SelectorRow("时", parts.hour, listOf("HH" to "24 小时", "hh" to "12 小时")) {
                    parts = parts.copy(hour = it)
                }
                SelectorRow("分", parts.minute, listOf("mm" to "显示", "" to "不显示")) {
                    parts = parts.copy(minute = it)
                }
                SelectorRow("秒", parts.second, listOf("ss" to "显示", "" to "不显示")) {
                    parts = parts.copy(second = it)
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    "所有列表、属性页与查看器里的时间都按这个格式显示。",
                    color = SunColors.TextTertiary,
                    fontSize = 10.sp,
                    lineHeight = 15.sp
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(pattern) }) {
                Text("确定", color = SunColors.Accent, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = SunColors.TextSecondary, fontSize = 13.sp) }
        }
    )
}

/** 一个「选择框」：左边标题，右边当前值 + 下拉箭头，点开是选项列表 */
@Composable
private fun SelectorRow(
    label: String,
    value: String,
    options: List<Pair<String, String>>,
    onPick: (String) -> Unit
) {
    var open by remember { mutableStateOf(false) }
    val shown = options.firstOrNull { it.first == value }?.second ?: value
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = SunColors.TextSecondary, fontSize = 12.5.sp, modifier = Modifier.width(44.dp))
        Box(Modifier.weight(1f)) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(SunColors.Surface2)
                    .clickable { open = true }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(shown.ifEmpty { "不显示" }, color = SunColors.TextPrimary, fontSize = 12.sp)
                Spacer(Modifier.width(10.dp))
                Icon(
                    Icons.Outlined.KeyboardArrowDown,
                    null,
                    tint = SunColors.TextTertiary,
                    modifier = Modifier.size(16.dp)
                )
            }
            DropdownMenu(
                expanded = open,
                onDismissRequest = { open = false },
                modifier = Modifier.background(SunColors.Surface4, SunShapes.Medium)
            ) {
                options.forEach { (key, text) ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                text,
                                color = if (key == value) SunColors.Accent else SunColors.TextPrimary,
                                fontSize = 12.5.sp
                            )
                        },
                        onClick = {
                            open = false
                            onPick(key)
                        }
                    )
                }
            }
        }
    }
}
