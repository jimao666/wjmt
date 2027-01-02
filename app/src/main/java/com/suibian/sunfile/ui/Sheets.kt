package com.suibian.sunfile.ui

import kotlinx.coroutines.launch

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.DataObject
import androidx.compose.material.icons.outlined.CompareArrows
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Brush
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import com.suibian.sunfile.ui.components.SunAlertDialog as AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.suibian.sunfile.data.Archives
import com.suibian.sunfile.data.ConflictPolicy
import com.suibian.sunfile.data.UpdateMode
import com.suibian.sunfile.data.FileEntry
import com.suibian.sunfile.data.FileKinds
import com.suibian.sunfile.data.OpenMode
import com.suibian.sunfile.data.SortMode
import com.suibian.sunfile.ui.theme.Motion
import com.suibian.sunfile.ui.components.SunDialog
import com.suibian.sunfile.ui.components.DialogSpec
import com.suibian.sunfile.ui.components.sunDialogFrame
import com.suibian.sunfile.ui.theme.SunColors
import com.suibian.sunfile.ui.theme.glassCard
import com.suibian.sunfile.ui.theme.SunShapes
import com.suibian.sunfile.ui.theme.NumberStyle
import com.suibian.sunfile.util.Fmt
import java.io.File

sealed interface SheetKind {
    data object New : SheetKind
    data object Sort : SheetKind
    data object Path : SheetKind
    data class Bookmarks(val side: Int = 0) : SheetKind
    data class Entry(val entry: FileEntry) : SheetKind
    data class OpenWith(val file: File) : SheetKind
    data class Apk(val file: File) : SheetKind
    data object OpenWithManager : SheetKind
}

sealed interface DialogKind {
    data class Rename(val file: File) : DialogKind
    data object NewFolder : DialogKind
    data object NewFile : DialogKind
    data class Delete(val paths: List<String>) : DialogKind
    data class Properties(val file: File) : DialogKind
    data class Compress(val paths: List<String>) : DialogKind
    data class BatchRename(val paths: List<String>) : DialogKind
    data class Checksum(val file: File) : DialogKind
    data class Chmod(val file: File, val current: String?) : DialogKind
    data class ZipRename(val zip: File, val entry: String) : DialogKind
    data class ArchiveDelete(val zip: File, val entries: List<String>, val pane: Int) : DialogKind
    /**
     * 把本地文件添加到另一栏正在浏览的压缩包里。
     *
     * [pane] 是目标栏（压缩包那一栏），[targetPrefix] 是包内当前所在目录，
     * [sources] 只能是本地路径 —— 压缩包内条目得先解压出来。
     */
    data class AddToArchive(
        val zip: File,
        val pane: Int,
        /** 目标压缩包所在栏的当前真实路径，仅用于在弹窗里显示 */
        val archivePath: String,
        val sources: List<String>
    ) : DialogKind
    /** 解压目标选择：names=null 表示整个压缩包，非空表示压缩包内条目。 */
    data class Extract(
        val archive: File,
        val names: List<String>?,
        val currentDir: File,
        val otherDir: File
    ) : DialogKind
    data class Filter(val current: String) : DialogKind
    data class Goto(val current: String) : DialogKind
    data object About : DialogKind
    data object SupportDeveloper : DialogKind
}

/** 弹窗外壳：所有原底部面板统一改为居中卡片 */
@Composable
private fun Sheet(
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    // 统一居中：与其他弹窗同一把尺子（92% 宽 / 440dp / 22dp 圆角）
    SunDialog(onDismiss = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = DialogSpec.MaxHeight)
                .padding(bottom = 10.dp)
        ) {
            content()
        }
    }
}

@Composable
fun NewSheet(onDismiss: () -> Unit, onFolder: () -> Unit, onFile: () -> Unit) {
    Sheet(onDismiss) {
        Text(
            "新建",
            color = SunColors.TextPrimary,
            fontSize = 17.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(start = 20.dp, bottom = 14.dp)
        )
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            OptionCard(Icons.Outlined.CreateNewFolder, "文件夹", SunColors.Folder, Modifier.weight(1f), onFolder)
            OptionCard(Icons.Outlined.Description, "文件", SunColors.Accent, Modifier.weight(1f), onFile)
        }
        Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun OptionCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier
            .height(92.dp)
            .glassCard(radius = 14.dp, strength = 0.85f, base = SunColors.Surface3)
            .clickable { onClick() }
            .padding(16.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(22.dp))
        Spacer(Modifier.height(8.dp))
        Text(label, color = SunColors.TextPrimary, fontSize = 13.sp)
    }
}

@Composable
fun SortSheet(
    current: SortMode,
    ascending: Boolean,
    onPick: (SortMode) -> Unit,
    onDismiss: () -> Unit
) {
    Sheet(onDismiss) {
        Text(
            "排序方式",
            color = SunColors.TextPrimary,
            fontSize = 17.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(start = 20.dp, bottom = 8.dp)
        )
        SortMode.entries.forEach { mode ->
            val active = mode == current
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { onPick(mode) }
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    mode.label,
                    color = if (active) SunColors.Accent else SunColors.TextPrimary,
                    fontSize = 13.5.sp,
                    modifier = Modifier.weight(1f)
                )
                if (active) {
                    Text(
                        if (ascending) "升序 ↑" else "降序 ↓",
                        color = SunColors.TextTertiary,
                        fontSize = 10.5.sp
                    )
                    Spacer(Modifier.width(8.dp))
                    Icon(Icons.Default.Check, null, tint = SunColors.Accent, modifier = Modifier.size(16.dp))
                }
            }
        }
        Text(
            "再次点击同一项可切换升序 / 降序",
            color = SunColors.TextTertiary,
            fontSize = 9.5.sp,
            modifier = Modifier.padding(start = 20.dp, top = 4.dp, bottom = 8.dp)
        )
    }
}

@Composable
fun EntrySheet(
    entry: FileEntry,
    bookmarked: Boolean,
    onDismiss: () -> Unit,
    onOpen: () -> Unit,
    onOpenWith: () -> Unit,
    onRename: () -> Unit,
    onProperties: () -> Unit,
    onCopyPath: () -> Unit,
    onShare: () -> Unit,
    onCompress: () -> Unit,
    onBookmark: () -> Unit,
    onDelete: () -> Unit,
    onInstall: () -> Unit = {},
    onOpenAsText: () -> Unit = {}
) {
    val kind = FileKinds.kindOf(entry.file)
    val isApk = entry.file.extension.equals("apk", true)
    Sheet(onDismiss) {
        Column(Modifier.padding(horizontal = 20.dp)) {
            Text(
                entry.name,
                color = SunColors.TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                "${if (entry.isDir) "文件夹" else Fmt.size(entry.size)} · ${Fmt.time(entry.lastModified)}",
                color = SunColors.TextTertiary,
                fontSize = 10.sp
            )
        }
        Spacer(Modifier.height(10.dp))
        SheetRow(
            if (entry.isDir) Icons.Outlined.FolderOpen else Icons.Outlined.OpenInNew,
            if (entry.isDir) "进入文件夹" else "打开",
            onOpen
        )
        if (!entry.isDir) {
            SheetRow(Icons.Outlined.OpenInNew, "打开方式…", onOpenWith)
        }
        if (isApk) {
            SheetRow(Icons.Outlined.Terminal, "安装", onInstall)
        }
        if (!entry.isDir && kind != com.suibian.sunfile.data.FileKind.TEXT) {
            SheetRow(Icons.Outlined.TextFields, "用文本打开", onOpenAsText)
        }
        SheetRow(Icons.Outlined.DriveFileRenameOutline, "重命名", onRename)
        SheetRow(Icons.Outlined.Info, "属性", onProperties)
        SheetRow(Icons.Outlined.ContentCopy, "复制路径", onCopyPath)
        if (!entry.isDir) {
            SheetRow(Icons.Outlined.Share, "分享", onShare)
            SheetRow(Icons.Outlined.Archive, "压缩为 ZIP", onCompress)
        }
        SheetRow(
            Icons.Outlined.BookmarkBorder,
            if (bookmarked) "取消收藏" else "收藏此路径",
            onBookmark
        )
        SheetRow(Icons.Outlined.Delete, "删除", onDelete, danger = true)
    }
}

@Composable
private fun SheetRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    danger: Boolean = false
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            icon,
            null,
            tint = if (danger) SunColors.Danger else SunColors.TextSecondary,
            modifier = Modifier.size(18.dp)
        )
        Spacer(Modifier.width(14.dp))
        Text(label, color = if (danger) SunColors.Danger else SunColors.TextPrimary, fontSize = 13.sp)
    }
}

@Composable
fun PathSheet(
    current: String,
    bookmarks: List<String>,
    onDismiss: () -> Unit,
    onGo: (String) -> Unit
) {
    var value by remember { mutableStateOf(current) }
    val quick = (listOf(
        "/storage/emulated/0",
        "/storage/emulated/0/Download",
        "/storage/emulated/0/Documents",
        "/storage/emulated/0/Android/data",
        "/"
    ) + bookmarks).distinct()
    Sheet(onDismiss) {
        Text(
            "跳转路径",
            color = SunColors.TextPrimary,
            fontSize = 17.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(start = 20.dp, bottom = 12.dp)
        )
        SunTextField(
            value = value,
            onValueChange = { value = it },
            label = "绝对路径",
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            mono = true,
            imeAction = ImeAction.Go,
            onDone = { if (value.isNotBlank()) onGo(value.trim()) }
        )
        Spacer(Modifier.height(8.dp))
        Column(Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState())) {
            quick.forEach { p ->
                Text(
                    p,
                    color = SunColors.TextSecondary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onGo(p) }
                        .padding(horizontal = 20.dp, vertical = 11.dp)
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.End
        ) {
            TextButton(onClick = { if (value.isNotBlank()) onGo(value.trim()) }) {
                Text("跳转", color = SunColors.Accent, fontSize = 13.sp)
            }
        }
    }
}

@Composable
fun BookmarkSheet(
    bookmarks: List<String>,
    current: String,
    onDismiss: () -> Unit,
    onGo: (String) -> Unit,
    onRemove: (String) -> Unit
) {
    Sheet(onDismiss) {
        Text(
            "收藏路径",
            color = SunColors.TextPrimary,
            fontSize = 17.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(start = 20.dp, bottom = 10.dp)
        )
        if (bookmarks.isEmpty()) {
            Text(
                "还没有收藏。在文件菜单中选择「收藏此路径」即可添加。",
                color = SunColors.TextTertiary,
                fontSize = 11.5.sp,
                lineHeight = 17.sp,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 15.dp)
            )
        } else {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                bookmarks.forEach { p ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onGo(p) }
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Outlined.Folder,
                            null,
                            tint = if (p == current) SunColors.Accent else SunColors.Folder,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            p,
                            // 当前路径靠字重和正文色强调，不再用蓝字：白底蓝字只有 3.4:1
                            color = if (p == current) SunColors.TextPrimary else SunColors.TextSecondary,
                            fontSize = 11.sp,
                            fontWeight = if (p == current) FontWeight.Medium else FontWeight.Normal,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            "移除",
                            color = SunColors.Danger,
                            fontSize = 10.5.sp,
                            modifier = Modifier
                                .clip(SunShapes.Small)
                                .clickable { onRemove(p) }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * 打开方式选择：顶部按用途分页，左右滑动或点标签切换。
 * 方块只留图标与名称——用途由分组说明，不再逐格写解释。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun OpenWithSheet(
    file: File,
    remembered: OpenMode?,
    onDismiss: () -> Unit,
    onPick: (OpenMode) -> Unit,
    onPickAndRemember: (OpenMode) -> Unit,
    onSetDefault: (OpenMode) -> Unit = {},
    onManage: () -> Unit = {}
) {
    var remember by remember { mutableStateOf(false) }
    val rawExt = FileKinds.extensionOf(file)
    val kind = FileKinds.kindOf(file)
    // 全部打开方式都在这里，按「预览 / 编辑 / 工具 / 其他」四组摊开。
    // 与 MT 的做法一致：不隐藏任何一项，只是把最合适的排到对应文件的组里。
    val preview = buildList {
        when (kind) {
            com.suibian.sunfile.data.FileKind.OFFICE -> add(OpenMode.DOCUMENT)
            com.suibian.sunfile.data.FileKind.PDF -> add(OpenMode.PDF)
            com.suibian.sunfile.data.FileKind.IMAGE -> add(OpenMode.IMAGE)
            com.suibian.sunfile.data.FileKind.AUDIO -> add(OpenMode.AUDIO)
            com.suibian.sunfile.data.FileKind.VIDEO -> add(OpenMode.VIDEO)
            else -> Unit
        }
        if (FileKinds.isZipReadable(file)) add(OpenMode.ARCHIVE)
        if (file.name.lowercase().endsWith(".9.png")) add(OpenMode.NINEPATCH)
        if (file.name.lowercase().endsWith(".arsc")) add(OpenMode.ARSC)
        if (kind == com.suibian.sunfile.data.FileKind.APK) {
            add(OpenMode.INFO)
            add(OpenMode.AXML)
            add(OpenMode.AXML_EDIT)
            add(OpenMode.SMALI)
            add(OpenMode.DEX)
            add(OpenMode.ARSC)
        }
        // 专属工具：只有对应类型才排进第一组，其余类型仍可在「工具」组里手动选
        when (rawExt) {
            "xml" -> add(OpenMode.XML)
            "html", "htm", "xhtml" -> add(OpenMode.HTML)
            "svg" -> add(OpenMode.SVG)
            "jar" -> add(OpenMode.JAR)
            "apks", "xapk" -> add(OpenMode.APKS)
            "ttf", "otf", "ttc" -> add(OpenMode.FONT)
            "class" -> add(OpenMode.CLASS)
            "sh", "bash", "zsh" -> add(OpenMode.SCRIPT)
            "mtz", "mtp" -> add(OpenMode.PLUGIN)
            "jks", "keystore", "p12", "bks" -> add(OpenMode.SIGN)
            "db", "sqlite", "sqlite3", "db3" -> add(OpenMode.SQLITE)
        }
    }.distinct()

    val edit = listOf(OpenMode.TEXT, OpenMode.HEX, OpenMode.XML, OpenMode.HTML, OpenMode.SCRIPT, OpenMode.SQLITE)
    val tools = listOf(
        OpenMode.SVG, OpenMode.JAR, OpenMode.APKS, OpenMode.CLASS, OpenMode.DEX,
        OpenMode.ARSC, OpenMode.NINEPATCH, OpenMode.AXML, OpenMode.AXML_EDIT,
        OpenMode.SMALI, OpenMode.INFO, OpenMode.FONT, OpenMode.PLUGIN,
        OpenMode.SIGN, OpenMode.COMPARE
    )
    val other = listOf(OpenMode.AUDIO, OpenMode.VIDEO, OpenMode.IMAGE, OpenMode.ARCHIVE, OpenMode.EXTERNAL)
    val groups = buildList {
        if (preview.isNotEmpty()) add("预览" to preview)
        add("编辑" to edit)
        add("工具" to tools)
        add("其他" to other)
    }
    val pager = androidx.compose.foundation.pager.rememberPagerState(pageCount = { groups.size })
    val scope = rememberCoroutineScope()

    Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            Modifier
                .sunDialogFrame()
                .clip(SunShapes.Dialog)
                .background(SunColors.Surface4)
                .navigationBarsPadding()
        ) {
            Row(
                Modifier.fillMaxWidth().padding(start = 18.dp, top = 14.dp, end = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "打开方式",
                        color = SunColors.TextPrimary,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        file.name + if (rawExt.isNotEmpty()) "  ·  .$rawExt" else "",
                        color = SunColors.TextTertiary,
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    "管理",
                    color = SunColors.Accent,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .clip(SunShapes.Small)
                        .clickable { onManage() }
                        .padding(horizontal = 8.dp, vertical = 5.dp)
                )
            }

            Row(Modifier.fillMaxWidth().padding(start = 14.dp, top = 10.dp, bottom = 2.dp)) {
                groups.forEachIndexed { i, group ->
                    val active = pager.currentPage == i
                    Text(
                        group.first,
                        color = if (active) SunColors.Accent else SunColors.TextSecondary,
                        fontSize = 12.5.sp,
                        fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                        modifier = Modifier
                            .clip(SunShapes.Small)
                            .clickable { scope.launch { pager.animateScrollToPage(i) } }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }

            androidx.compose.foundation.pager.HorizontalPager(
                state = pager,
                modifier = Modifier.fillMaxWidth().height(248.dp)
            ) { page ->
                val modes = groups[page].second
                // 「工具」组有 15 项，一屏放不下：pager 高度固定，内部自己滚
                Column(
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 6.dp, vertical = 6.dp)
                ) {
                    modes.chunked(3).forEach { line ->
                        Row(Modifier.fillMaxWidth()) {
                            line.forEach { mode ->
                                OpenModeTile(
                                    mode = mode,
                                    isDefault = remembered == mode,
                                    modifier = Modifier.weight(1f),
                                    onClick = { if (remember) onPickAndRemember(mode) else onPick(mode) },
                                    onLongClick = { onSetDefault(mode) }
                                )
                            }
                            repeat(3 - line.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }

            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { remember = !remember }
                    .padding(start = 14.dp, end = 18.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(
                    checked = remember,
                    onCheckedChange = { remember = it },
                    colors = CheckboxDefaults.colors(
                        checkedColor = SunColors.Accent,
                        uncheckedColor = SunColors.TextTertiary
                    ),
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    if (rawExt.isEmpty()) "记住这个选择" else "以后 .$rawExt 都用它",
                    color = SunColors.TextSecondary,
                    fontSize = 11.5.sp
                )
                Spacer(Modifier.weight(1f))
                Text(
                    "关闭",
                    color = SunColors.TextSecondary,
                    fontSize = 12.5.sp,
                    modifier = Modifier
                        .clip(SunShapes.Small)
                        .clickable { onDismiss() }
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun OpenModeTile(
    mode: OpenMode,
    isDefault: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    Column(
        modifier
            .clip(SunShapes.Small)
            .combinedClickable(onLongClick = onLongClick, onClick = onClick)
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            Modifier
                .size(54.dp)
                .clip(SunShapes.Tile)
                .background(modeColor(mode)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                modeIcon(mode),
                null,
                tint = Color.White,
                modifier = Modifier.size(26.dp)
            )
        }
        Spacer(Modifier.height(7.dp))
        Text(
            mode.label,
            color = if (isDefault) SunColors.Accent else SunColors.TextPrimary,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (isDefault) {
            Text("默认", color = SunColors.Accent.copy(alpha = 0.8f), fontSize = 8.sp)
        }
    }
}

/** 每个功能方块各有自己的颜色，按用途分组取色 */
private fun modeColor(mode: OpenMode): Color = when (mode) {
    OpenMode.TEXT -> Color(0xFF2F6FD0)
    OpenMode.HEX -> Color(0xFF5B8A91)
    OpenMode.XML -> Color(0xFF3E8E7E)
    OpenMode.IMAGE -> Color(0xFF2AA79B)
    OpenMode.AUDIO -> Color(0xFFDE474E)
    OpenMode.VIDEO -> Color(0xFF7A5BD3)
    OpenMode.DOCUMENT -> Color(0xFF3B72C4)
    OpenMode.PDF -> Color(0xFFC0503F)
    OpenMode.ARCHIVE -> Color(0xFF8B5E3C)
    OpenMode.AXML -> Color(0xFF2E8B8B)
    OpenMode.DEX -> Color(0xFF4F8F8A)
    OpenMode.INFO -> Color(0xFF3FA45B)
    OpenMode.ARSC -> Color(0xFF7C6BD6)
    OpenMode.NINEPATCH -> Color(0xFF2F9E75)
    OpenMode.AXML_EDIT -> Color(0xFFB07A3A)
    OpenMode.SMALI -> Color(0xFF4C8BF5)
    OpenMode.FONT -> Color(0xFF9B5BB5)
    OpenMode.HTML -> Color(0xFFCB6A2E)
    OpenMode.JAR -> Color(0xFFA8762E)
    OpenMode.APKS -> Color(0xFF2F8E5B)
    OpenMode.SIGN -> Color(0xFF8E5BC0)
    OpenMode.SVG -> Color(0xFF2E9BAA)
    OpenMode.CLASS -> Color(0xFF5B7AC0)
    OpenMode.SCRIPT -> Color(0xFF4C7A55)
    OpenMode.PLUGIN -> Color(0xFFB0563E)
    OpenMode.COMPARE -> Color(0xFF6B6FC0)
    OpenMode.SQLITE -> Color(0xFF3F6F8F)
    OpenMode.EXTERNAL -> Color(0xFF566573)
}

private fun modeIcon(mode: OpenMode) = when (mode) {
    OpenMode.TEXT -> Icons.Outlined.TextFields
    OpenMode.HEX -> Icons.Outlined.Terminal
    OpenMode.XML -> Icons.Outlined.Code
    OpenMode.IMAGE -> Icons.Outlined.Image
    OpenMode.AUDIO -> Icons.Outlined.MusicNote
    OpenMode.VIDEO -> Icons.Outlined.Movie
    OpenMode.DOCUMENT -> Icons.Outlined.Description
    OpenMode.PDF -> Icons.Outlined.Description
    OpenMode.ARCHIVE -> Icons.Outlined.Archive
    OpenMode.AXML -> Icons.Outlined.Code
    OpenMode.DEX -> Icons.Outlined.DataObject
    OpenMode.INFO -> Icons.Outlined.Android
    OpenMode.ARSC -> Icons.Outlined.DataObject
    OpenMode.NINEPATCH -> Icons.Outlined.Image
    OpenMode.AXML_EDIT -> Icons.Outlined.DriveFileRenameOutline
    OpenMode.SMALI -> Icons.Outlined.Code
    OpenMode.FONT -> Icons.Outlined.TextFields
    OpenMode.HTML -> Icons.Outlined.Language
    OpenMode.JAR -> Icons.Outlined.Archive
    OpenMode.APKS -> Icons.Outlined.Android
    OpenMode.SIGN -> Icons.Outlined.Fingerprint
    OpenMode.SVG -> Icons.Outlined.Brush
    OpenMode.CLASS -> Icons.Outlined.DataObject
    OpenMode.SCRIPT -> Icons.Outlined.Terminal
    OpenMode.PLUGIN -> Icons.Outlined.Extension
    OpenMode.COMPARE -> Icons.Outlined.CompareArrows
    OpenMode.SQLITE -> Icons.Outlined.Storage
    OpenMode.EXTERNAL -> Icons.Outlined.OpenInNew
}

/** 默认打开方式管理：列出已记住的类型，可逐条删除或全部清除 */
@Composable
fun OpenWithManagerSheet(
    mapping: Map<String, OpenMode>,
    onRemove: (String) -> Unit,
    onClearAll: () -> Unit,
    onDismiss: () -> Unit
) {
    Sheet(onDismiss) {
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("默认打开方式", color = SunColors.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                Text(
                    if (mapping.isEmpty()) "还没有为任何类型指定默认方式" else "${mapping.size} 个类型已指定",
                    color = SunColors.TextTertiary,
                    fontSize = 9.5.sp
                )
            }
            if (mapping.isNotEmpty()) {
                Text(
                    "全部清除",
                    color = SunColors.Danger,
                    fontSize = 11.sp,
                    modifier = Modifier
                        .clip(SunShapes.Small)
                        .clickable { onClearAll() }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }
        mapping.entries.sortedBy { it.key }.forEach { (ext, mode) ->
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    ".${ext.ifEmpty { "无扩展名" }}",
                    color = SunColors.TextPrimary,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.width(110.dp)
                )
                Text(mode.label, color = SunColors.TextSecondary, fontSize = 11.sp, modifier = Modifier.weight(1f))
                Icon(
                    Icons.Outlined.Close,
                    null,
                    tint = SunColors.TextTertiary,
                    modifier = Modifier
                        .size(18.dp)
                        .clip(CircleShape)
                        .clickable { onRemove(ext) }
                )
            }
        }
        Spacer(Modifier.height(10.dp))
    }
}

// ---------------- 输入与提示 ----------------

/** 浮动标签输入框：聚焦时只加深阴影，不画黑框 */
@Composable
fun SunTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    mono: Boolean = false,
    password: Boolean = false,
    imeAction: ImeAction = ImeAction.Done,
    onDone: () -> Unit = {}
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val elevation by animateDpAsState(
        targetValue = if (focused) 10.dp else 0.dp,
        animationSpec = tween(Motion.Base),
        label = "fieldShadow"
    )
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        label = { Text(label, fontSize = 12.sp) },
        textStyle = androidx.compose.ui.text.TextStyle(
            fontSize = 13.sp,
            color = SunColors.TextPrimary,
            fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default
        ),
        keyboardOptions = KeyboardOptions(
            imeAction = imeAction,
            keyboardType = if (password) KeyboardType.Password else KeyboardType.Text
        ),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        interactionSource = interaction,
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = SunColors.Surface4,
            unfocusedContainerColor = SunColors.Surface4,
            // 未聚焦时原来用的是全透明描边：OutlinedTextField 的浮动标签是
            // 画在描边的「缺口」上的，描边透明就等于缺口不存在，
            // 标签会压在色块边缘上，看起来像被切了一半——这就是新建
            // 文件 / 文件夹弹窗里那处「文字异常」。
            focusedBorderColor = SunColors.Accent.copy(alpha = 0.75f),
            unfocusedBorderColor = SunColors.Hairline,
            focusedLabelColor = SunColors.Accent,
            unfocusedLabelColor = SunColors.TextTertiary,
            cursorColor = SunColors.Accent,
            focusedTextColor = SunColors.TextPrimary,
            unfocusedTextColor = SunColors.TextPrimary
        ),
        shape = SunShapes.Small,
        modifier = modifier.shadow(elevation, SunShapes.Small, ambientColor = Color.Black, spotColor = Color.Black)
    )
}

@Composable
fun ArchiveLogPanel(
    title: String,
    lines: List<String>,
    running: Boolean,
    progress: Float = 0f,
    current: String = "",
    ok: Boolean = true,
    maxHeight: androidx.compose.ui.unit.Dp = 180.dp,
    modifier: Modifier = Modifier
) {
    val scroll = rememberScrollState()
    // 新日志进来时贴到底部，否则用户永远只看到开头几行
    androidx.compose.runtime.LaunchedEffect(lines.size) { scroll.animateScrollTo(scroll.maxValue) }
    Column(
        modifier
            .fillMaxWidth()
            .glassCard(radius = 10.dp)
            .padding(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                title,
                color = SunColors.TextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f)
            )
            Text(
                if (running) "进行中" else if (ok) "完成" else "有错误",
                color = when {
                    running -> SunColors.Accent
                    ok -> SunColors.TextTertiary
                    else -> SunColors.Danger
                },
                fontSize = 10.sp
            )
        }
        if (running) {
            // material3 1.2.x 只提供 Float 版的 progress
            androidx.compose.material3.LinearProgressIndicator(
                progress = progress,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                color = SunColors.Accent,
                trackColor = SunColors.Surface3
            )
            if (current.isNotBlank()) {
                Text(
                    current,
                    color = SunColors.TextTertiary,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        }
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = maxHeight)
                .padding(top = 8.dp)
                .verticalScroll(scroll)
        ) {
            lines.forEach { line ->
                Text(
                    line,
                    color = when {
                        line.startsWith("✗") -> SunColors.Danger
                        line.startsWith("✓") -> SunColors.TextSecondary
                        line.startsWith("⤼") -> SunColors.TextTertiary
                        else -> SunColors.TextTertiary
                    },
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(vertical = 1.dp)
                )
            }
        }
    }
}

/**
 * 「添加」到另一栏压缩包。
 *
 * 布局：标题 → 地址输入框（自动填当前路径，可改）→ 压缩级别（单选）
 * → 更新方式（单选）→ 关闭 / 确定。
 */
@Composable
fun AddToArchiveDialog(
    archivePath: String,
    level: Int,
    mode: UpdateMode,
    onLevel: (Int) -> Unit,
    onMode: (UpdateMode) -> Unit,
    confirmText: String = "确定",
    onConfirm: (path: String) -> Unit,
    onDismiss: () -> Unit
) {
    // 路径输入框默认留空（= 添加到当前压缩包目录）；下面单独显示压缩包路径
    var path by remember(archivePath) { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SunColors.Surface4,
        shape = SunShapes.Dialog,
        title = { Text("添加", color = SunColors.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Medium) },
        text = {
            Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                SunTextField(
                    value = path,
                    onValueChange = { path = it },
                    label = "路径（留空=当前压缩包目录）",
                    modifier = Modifier.fillMaxWidth(),
                    mono = true
                )
                Text(
                    "压缩包：$archivePath",
                    color = SunColors.TextTertiary,
                    fontSize = 10.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 4.dp)
                )
                SectionLabel("压缩级别")
                OptionCircles(
                    options = LEVEL_OPTIONS.map { it.first },
                    selected = LEVEL_OPTIONS.indexOfFirst { it.second == level }.coerceAtLeast(0),
                    onSelect = { onLevel(LEVEL_OPTIONS[it].second) }
                )
                SectionLabel("更新方式")
                OptionCircles(
                    options = UpdateMode.entries.map { it.label },
                    selected = UpdateMode.entries.indexOf(mode).coerceAtLeast(0),
                    onSelect = { onMode(UpdateMode.entries[it]) }
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(path.trim()) }) {
                Text(confirmText, color = SunColors.Accent, fontSize = 13.sp)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("关闭", color = SunColors.TextSecondary, fontSize = 13.sp) } }
    )
}

/** 分组小标题：左对齐、统一间距，弹窗里各段排列才不会忽松忽紧 */
@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        color = SunColors.TextSecondary,
        fontSize = 11.sp,
        modifier = Modifier.padding(top = 12.dp, bottom = 2.dp)
    )
}

/** 压缩级别：值 0/1/3/6/9 与 ZipArchive 的 level 对应 */
private val LEVEL_OPTIONS = listOf(
    "存储" to 0,
    "快速" to 1,
    "标准" to 6,
    "极限" to 9
)

/**
 * 圆形选择项：水平排列，选中的那个填充强调色。
 * 添加与解压弹窗的所有选择框都用它，保持一致的观感。
 */
/**
 * 单选按钮列表：每行一个圆形按钮 + 文字。
 *
 * [vertical] 为 true 时竖排（解压弹窗），否则横排换行（添加弹窗）。
 * 选中态用实心圆点表达，而不是只换背景色 —— 一眼能看出「这是单选」。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OptionCircles(
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    vertical: Boolean = false
) {
    val content: @Composable (Int, String) -> Unit = { index, label ->
        val on = index == selected
        Row(
            Modifier
                .then(if (vertical) Modifier.fillMaxWidth() else Modifier)
                .clip(RoundedCornerShape(10.dp))
                .clickable { onSelect(index) }
                .padding(horizontal = 6.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 外圈 + 内点：Material 单选按钮的经典形态
            Box(
                Modifier
                    .size(17.dp)
                    .border(1.5.dp, if (on) SunColors.Accent else SunColors.TextTertiary.copy(alpha = 0.6f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                if (on) {
                    Box(Modifier.size(9.dp).background(SunColors.Accent, CircleShape))
                }
            }
            Spacer(Modifier.width(8.dp))
            Text(
                label,
                color = if (on) SunColors.TextPrimary else SunColors.TextSecondary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
    if (vertical) {
        Column(modifier.fillMaxWidth()) {
            options.forEachIndexed { index, label -> content(index, label) }
        }
    } else {
        FlowRow(
            modifier = modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            maxItemsInEachRow = 3
        ) {
            options.forEachIndexed { index, label -> content(index, label) }
        }
    }
}

/**
 * 解压弹窗。
 *
 * 顺序：目标单选（竖排）→ 地址输入框 → 另一栏选项（在编辑框下面）
 * → 同名文件处理 → 关闭 / 确定。编辑框本身沿用统一的 SunTextField。
 */
@Composable
fun ExtractDialog(
    archivePath: String,
    defaultDir: String,
    otherDir: String?,
    otherInArchive: Boolean,
    policy: ConflictPolicy,
    onPolicyChange: (ConflictPolicy) -> Unit,
    onExtract: (dest: String) -> Unit,
    onDismiss: () -> Unit
) {
    var dest by remember(defaultDir) { mutableStateOf(defaultDir) }
    var choice by remember { mutableStateOf(0) }
    // 「解压到文件夹」= 放一个与压缩包同名的文件夹里，不和现有文件混在一起
    val sameName = archivePath.substringAfterLast('/').substringBeforeLast('.').ifEmpty { "解压结果" }
    val folderDir = File(defaultDir, sameName).absolutePath
    // 另一栏单独成项，排在编辑框下面
    val canOther = otherDir != null && !otherInArchive
    val targets = listOf("解压到当前目录" to defaultDir, "解压到文件夹" to folderDir)
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SunColors.Surface4,
        shape = SunShapes.Dialog,
        title = { Text("解压", color = SunColors.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Medium) },
        text = {
            Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
                OptionCircles(
                    options = targets.map { it.first },
                    // 选了「另一栏」之后这两项都不再高亮：choice 为 -1 表示目标是别处
                    selected = if (choice in targets.indices) choice else -1,
                    onSelect = { index ->
                        choice = index
                        dest = targets[index].second
                    },
                    vertical = true
                )
                SunTextField(
                    value = dest,
                    onValueChange = { dest = it },
                    label = "解压地址",
                    mono = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                )
                // 另一栏路径选择：放在编辑框下面，点了就把地址换成对面栏的路径
                OptionCircles(
                    options = listOf(
                        if (otherInArchive) "解压到另一栏（对面也在压缩包里）" else "解压到另一栏"
                    ),
                    selected = if (dest == otherDir) 0 else -1,
                    onSelect = {
                        if (canOther && otherDir != null) {
                            choice = -1
                            dest = otherDir
                        }
                    },
                    vertical = true,
                    modifier = Modifier.padding(top = 2.dp)
                )
                Text(
                    "压缩包：$archivePath",
                    color = SunColors.TextTertiary,
                    fontSize = 10.5.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 4.dp)
                )
                SectionLabel("同名文件")
                OptionCircles(
                    options = ConflictPolicy.entries.map { it.label },
                    selected = ConflictPolicy.entries.indexOf(policy).coerceAtLeast(0),
                    onSelect = { onPolicyChange(ConflictPolicy.entries[it]) },
                    vertical = true
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { if (dest.isNotBlank()) onExtract(dest.trim()) }) {
                Text("确定", color = SunColors.Accent, fontSize = 13.sp)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("关闭", color = SunColors.TextSecondary, fontSize = 13.sp) } }
    )
}

@Composable
fun InputDialog(
    title: String,
    label: String,
    initial: String,
    confirmText: String = "确定",
    allowPath: Boolean = false,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var value by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SunColors.Surface4,
        shape = SunShapes.Dialog,
        title = { Text(title, color = SunColors.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Medium) },
        text = {
            Column {
                SunTextField(
                    value = value,
                    onValueChange = { value = it },
                    label = label,
                    modifier = Modifier.fillMaxWidth(),
                    onDone = {
                        if (value.isNotBlank() && (allowPath || !value.contains("/"))) onConfirm(value.trim())
                    }
                )
                Text(
                    if (allowPath) "请输入完整目录路径" else "名称不能为空，且不能包含 /",
                    color = SunColors.TextTertiary,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(top = 8.dp, start = 4.dp)
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (value.isNotBlank() && (allowPath || !value.contains("/"))) onConfirm(value.trim())
            }) {
                Text(confirmText, color = SunColors.Accent, fontSize = 13.sp)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = SunColors.TextSecondary, fontSize = 13.sp) }
        }
    )
}

/**
 * 删除确认：默认勾选「移到回收站」，取消勾选即永久删除。
 * 这里单独成一个对话框，是因为删除是唯一会伤到数据的操作，
 * 需要把后果写在按钮上方，而不是藏进菜单。
 */
@Composable
fun DeleteDialog(
    count: Int,
    names: String,
    onConfirm: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    var toTrash by remember { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SunColors.Surface4,
        shape = SunShapes.Dialog,
        title = { Text("删除 $count 项", color = SunColors.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Medium) },
        text = {
            Column {
                Text(
                    names,
                    color = SunColors.TextSecondary,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    maxLines = 5,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(14.dp))
                Row(
                    Modifier.fillMaxWidth().clickable { toTrash = !toTrash },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = toTrash,
                        onCheckedChange = { toTrash = it },
                        colors = CheckboxDefaults.colors(
                            checkedColor = SunColors.Accent,
                            uncheckedColor = SunColors.TextTertiary,
                            checkmarkColor = Color.White
                        ),
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("移到回收站", color = SunColors.TextPrimary, fontSize = 13.sp)
                    Spacer(Modifier.weight(1f))
                    Text("30 天后清除", color = SunColors.TextTertiary, fontSize = 11.sp)
                }
                if (!toTrash) {
                    Text(
                        "将直接从磁盘删除，无法恢复",
                        color = SunColors.Danger,
                        fontSize = 11.5.sp,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(toTrash) }) {
                Text(
                    if (toTrash) "移到回收站" else "永久删除",
                    // 删除就是删除，即使进的是回收站：红色只留给这一类操作，
                    // 蓝留给「取消/次要」，用户不用为同一个动作记两套颜色
                    color = SunColors.Danger,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = SunColors.TextSecondary, fontSize = 13.sp) }
        }
    )
}

@Composable
fun ConfirmDialog(
    title: String,
    message: String,
    confirmText: String = "确定",
    danger: Boolean = false,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SunColors.Surface4,
        shape = SunShapes.Dialog,
        title = { Text(title, color = SunColors.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Medium) },
        text = {
            Text(
                message,
                color = SunColors.TextSecondary,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                fontFamily = if (message.contains("/")) FontFamily.Monospace else FontFamily.Default
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(confirmText, color = if (danger) SunColors.Danger else SunColors.Accent, fontSize = 13.sp)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = SunColors.TextSecondary, fontSize = 13.sp) }
        }
    )
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
fun PropertiesDialog(
    file: File,
    loader: suspend (File) -> Map<String, String>,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val props by produceState(initialValue = emptyMap<String, String>(), file) {
        value = loader(file)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SunColors.Surface4,
        shape = SunShapes.Dialog,
        title = { Text("属性", color = SunColors.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Medium) },
        text = {
            Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                if (props.isEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(15.dp), color = SunColors.Accent, strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("正在统计…", color = SunColors.TextSecondary, fontSize = 12.sp)
                    }
                } else {
                    props.forEach { (k, v) ->
                        // 长按任意一行复制它的值：路径、大小、权限串都能直接粘出去
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(SunShapes.Small)
                                .combinedClickable(
                                    onClick = {},
                                    onLongClick = {
                                        val cm = context.getSystemService(
                                            android.content.Context.CLIPBOARD_SERVICE
                                        ) as android.content.ClipboardManager
                                        cm.setPrimaryClip(
                                            android.content.ClipData.newPlainText(k, v)
                                        )
                                        android.widget.Toast.makeText(
                                            context,
                                            "已复制$k",
                                            android.widget.Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                )
                                .padding(vertical = 3.dp)
                        ) {
                            Text(k, color = SunColors.TextTertiary, fontSize = 10.5.sp, modifier = Modifier.width(64.dp))
                            Text(
                                v,
                                color = SunColors.TextPrimary,
                                fontSize = 11.sp,
                                lineHeight = 16.sp,
                                fontFamily = if (k == "路径") FontFamily.Monospace else FontFamily.Default,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭", color = SunColors.Accent, fontSize = 13.sp) }
        }
    )
}

@Composable
fun CompressDialog(
    paths: List<String>,
    onConfirm: (String, Archives.Format, Int, String?) -> Unit,
    onDismiss: () -> Unit
) {
    val stem = when (paths.size) {
        1 -> File(paths.first()).name.substringBeforeLast('.').ifEmpty { "archive" }
        else -> "archive"
    }
    var format by remember { mutableStateOf(Archives.Format.ZIP) }
    var name by remember { mutableStateOf(stem) }
    var level by remember { androidx.compose.runtime.mutableIntStateOf(6) }
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    val levels = listOf(0 to "存储", 3 to "快速", 6 to "标准", 9 to "极限")

    // 压缩前体积：递归累加，放在 IO 线程算，目录很大时也不卡弹窗
    val before by produceState(0L, paths) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            paths.sumOf { sizeTree(File(it)) }
        }
    }
    // 预估压缩比：级别越高越小；只作参考，实际取决于内容是否已经压缩过
    val ratio = when (level) {
        0 -> 1.0
        3 -> 0.62
        6 -> 0.48
        else -> 0.40
    }
    val after = (before * ratio).toLong()

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SunColors.Surface4,
        shape = SunShapes.Dialog,
        title = {
            Text(
                "压缩 ${paths.size} 项",
                color = SunColors.TextPrimary,
                fontSize = 17.sp,
                fontWeight = FontWeight.Medium
            )
        },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                // 格式
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Archives.Format.entries.forEach { f ->
                        val active = f == format
                        Text(
                            f.label,
                            color = if (active) SunColors.Accent else SunColors.TextSecondary,
                            fontSize = 11.sp,
                            modifier = Modifier
                                .clip(SunShapes.Small)
                                .background(if (active) SunColors.AccentSoft else SunColors.Surface3)
                                .clickable { format = f }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                SunTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = "名称（自动补 .${format.ext}）",
                    modifier = Modifier.fillMaxWidth(),
                    mono = true
                )

                Spacer(Modifier.height(14.dp))
                Text("压缩级别", color = SunColors.TextTertiary, fontSize = 10.sp)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    levels.forEach { (v, label) ->
                        val active = v == level
                        Text(
                            label,
                            color = if (active) SunColors.Surface1 else SunColors.TextSecondary,
                            fontSize = 11.sp,
                            modifier = Modifier
                                .clip(SunShapes.Small)
                                .background(if (active) SunColors.Accent else SunColors.Surface3)
                                .clickable { level = v }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }

                // 体积变化紧跟在压缩级别后面：选级别时能立刻看到「省多少」
                if (before > 0) {
                    Row(
                        Modifier.fillMaxWidth().padding(top = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            com.suibian.sunfile.util.Fmt.size(before),
                            color = SunColors.TextSecondary,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            "  →  ",
                            color = SunColors.TextTertiary,
                            fontSize = 11.sp
                        )
                        Text(
                            com.suibian.sunfile.util.Fmt.size(after),
                            color = SunColors.Accent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            fontFamily = FontFamily.Monospace
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (before <= 0L) {
                                ""
                            } else {
                                val saved = ((1f - after.toFloat() / before) * 100).toInt()
                                "预估省 $saved%"
                            },
                            color = SunColors.TextTertiary,
                            fontSize = 9.5.sp
                        )
                        Spacer(Modifier.weight(1f))
                        Text(
                            "按当前级别预估",
                            color = SunColors.TextTertiary.copy(alpha = 0.7f),
                            fontSize = 9.sp
                        )
                    }
                } else {
                    Text(
                        "正在统计体积…",
                        color = SunColors.TextTertiary,
                        fontSize = 9.5.sp,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }

                if (format == Archives.Format.ZIP) {
                    Spacer(Modifier.height(14.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("密码", color = SunColors.TextTertiary, fontSize = 10.sp)
                            Spacer(Modifier.height(5.dp))
                            SunTextField(
                                value = password,
                                onValueChange = { password = it },
                                label = "留空则不加密",
                                password = !showPassword,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                        Icon(
                            if (showPassword) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                            "显示密码",
                            tint = SunColors.TextTertiary,
                            modifier = Modifier
                                .size(30.dp)
                                .clickable { showPassword = !showPassword }
                                .padding(5.dp)
                        )
                    }
                    Text(
                        "AES-256 加密，7-Zip / MT 管理器均可直接解压",
                        color = SunColors.TextTertiary,
                        fontSize = 9.sp,
                        modifier = Modifier.padding(top = 5.dp)
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (name.isNotBlank()) {
                    onConfirm(name.trim(), format, level, password.ifBlank { null })
                }
            }) {
                Text("开始", color = SunColors.Accent, fontSize = 13.sp)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = SunColors.TextSecondary, fontSize = 13.sp) }
        }
    )
}

@Composable
fun BatchRenameDialog(
    paths: List<String>,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var expr by remember { mutableStateOf(com.suibian.sunfile.data.RenameExpr.DEFAULT_EXPR) }
    val items = remember(paths) {
        paths.map { p ->
            val f = File(p)
            com.suibian.sunfile.data.RenameExpr.Item(f.name, f.lastModified())
        }
    }
    val preview = remember(expr, paths) {
        runCatching { com.suibian.sunfile.data.RenameExpr.preview(expr, items) }.getOrDefault(emptyList())
    }
    val tokens = listOf("{P}", "{S}", "{1}", "{z1}", "{T:yyyyMMdd}", "{AP}")
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SunColors.Surface4,
        shape = SunShapes.Dialog,
        title = {
            Column {
                Text("批量重命名 ${paths.size} 项", color = SunColors.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                Text("表达式决定新文件名，{P} 原名、{S} 后缀、{1} 递增", color = SunColors.TextTertiary, fontSize = 9.5.sp)
            }
        },
        text = {
            Column {
                SunTextField(
                    value = expr,
                    onValueChange = { expr = it },
                    label = "重命名表达式",
                    modifier = Modifier.fillMaxWidth(),
                    mono = true
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    tokens.forEach { t ->
                        Text(
                            t,
                            color = SunColors.TextSecondary,
                            fontSize = 9.5.sp,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier
                                .clip(SunShapes.Small)
                                .background(SunColors.Surface3)
                                .clickable { expr = expr + t }
                                .padding(horizontal = 7.dp, vertical = 4.dp)
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text("预览", color = SunColors.TextTertiary, fontSize = 9.5.sp)
                preview.take(5).forEachIndexed { i, n ->
                    Text(
                        "${File(paths[i]).name}  →  $n",
                        color = if (n == File(paths[i]).name) SunColors.TextTertiary else SunColors.TextSecondary,
                        fontSize = 9.5.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (preview.size > 5) {
                    Text("… 其余 ${preview.size - 5} 项", color = SunColors.TextTertiary, fontSize = 9.sp)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { if (expr.isNotBlank()) onConfirm(expr) }) {
                Text("重命名", color = SunColors.Accent, fontSize = 13.sp)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = SunColors.TextSecondary, fontSize = 13.sp) }
        }
    )
}

@Composable
fun ChecksumDialog(
    file: File,
    loader: suspend (File, String) -> String,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val values by produceState(initialValue = emptyMap<String, String>(), file) {
        val map = LinkedHashMap<String, String>()
        map["SHA-256"] = loader(file, "SHA-256")
        map["MD5"] = loader(file, "MD5")
        value = map
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SunColors.Surface4,
        shape = SunShapes.Dialog,
        title = { Text("校验和", color = SunColors.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Medium) },
        text = {
            Column {
                Text(file.name, color = SunColors.TextTertiary, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(8.dp))
                if (values.isEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(15.dp), color = SunColors.Accent, strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("正在计算…", color = SunColors.TextSecondary, fontSize = 11.sp)
                    }
                } else {
                    values.forEach { (k, v) ->
                        Text(k, color = SunColors.TextTertiary, fontSize = 9.5.sp, modifier = Modifier.padding(top = 6.dp))
                        Text(
                            v,
                            color = SunColors.TextPrimary,
                            fontSize = 9.5.sp,
                            lineHeight = 14.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("checksum", values.values.joinToString("\n")))
                Toast.makeText(context, "已复制校验和", Toast.LENGTH_SHORT).show()
            }) { Text("复制", color = SunColors.Accent, fontSize = 13.sp) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("关闭", color = SunColors.TextSecondary, fontSize = 13.sp) }
        }
    )
}

@Composable
fun AboutDialog(version: String, onDismiss: () -> Unit, onCheckUpdate: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SunColors.Surface4,
        shape = SunShapes.Dialog,
        title = { Text("SunDocument", color = SunColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Medium) },
        text = {
            Column {
                Text("版本 v$version", color = SunColors.TextSecondary, fontSize = 11.5.sp, fontFamily = FontFamily.Monospace)
                Spacer(Modifier.height(8.dp))
                Text(
                    "Kotlin + Jetpack Compose 实现的双栏文件管理器：线性图标、内置编辑器（语法高亮 / 补全 / 历史版本）、压缩包浏览、十六进制编辑器与大图查看器。",
                    color = SunColors.TextSecondary,
                    fontSize = 11.5.sp,
                    lineHeight = 18.sp
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "开发者  suibian-sun",
                    color = SunColors.TextPrimary,
                    fontSize = 11.5.sp
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    "github.com/suibian-sun/SunDocument",
                    color = SunColors.TextTertiary,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "依赖与灵感来源见「特别鸣谢」，共 ${com.suibian.sunfile.data.Credits.ALL.size} 项。",
                    color = SunColors.TextTertiary,
                    fontSize = 9.5.sp
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onCheckUpdate) { Text("检查更新", color = SunColors.Accent, fontSize = 13.sp) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("关闭", color = SunColors.TextSecondary, fontSize = 13.sp) }
        }
    )
}

// ---------------- APK 详情 ----------------

@Composable
fun ApkSheet(file: File, onDismiss: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val meta by androidx.compose.runtime.produceState<com.suibian.sunfile.util.ApkMeta?>(
        initialValue = null, file
    ) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            com.suibian.sunfile.util.ApkInspector.read(context, file)
        }
    }
    Sheet(onDismiss) {
        val m = meta
        if (m == null) {
            Row(
                Modifier.fillMaxWidth().padding(24.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CircularProgressIndicator(Modifier.size(16.dp), color = SunColors.Accent, strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text("正在解析安装包…", color = SunColors.TextSecondary, fontSize = 12.sp)
            }
            return@Sheet
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val icon = m.icon
            Box(
                Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(SunColors.Surface2),
                contentAlignment = Alignment.Center
            ) {
                if (icon != null) {
                    androidx.compose.foundation.Image(
                        bitmap = icon.asImageBitmap(),
                        contentDescription = null,
                        modifier = Modifier.size(40.dp)
                    )
                } else {
                    Icon(Icons.Outlined.Terminal, null, tint = SunColors.TextTertiary, modifier = Modifier.size(22.dp))
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    m.label,
                    color = SunColors.TextPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    m.packageName,
                    color = SunColors.TextTertiary,
                    fontSize = 9.5.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            MetaCell("版本", (m.versionName ?: "—") + " (${m.versionCode})", Modifier.weight(1f))
            MetaCell("SDK", "min ${m.minSdk} · target ${m.targetSdk}", Modifier.weight(1f))
            MetaCell("大小", Fmt.size(file.length()), Modifier.weight(1f))
        }

        if (m.permissions.isNotEmpty()) {
            Text(
                "权限 ${m.permissions.size}",
                color = SunColors.TextTertiary,
                fontSize = 10.sp,
                modifier = Modifier.padding(start = 20.dp, top = 14.dp, bottom = 4.dp)
            )
            Column(Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
                m.permissions.take(120).forEach { p ->
                    Text(
                        p,
                        color = SunColors.TextSecondary,
                        fontSize = 9.5.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 2.dp)
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
    }
}

@Composable
private fun MetaCell(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label, color = SunColors.TextTertiary, fontSize = 8.5.sp)
        Spacer(Modifier.height(2.dp))
        Text(value, color = SunColors.TextPrimary, fontSize = 10.5.sp, style = NumberStyle, maxLines = 1)
    }
}

// ---------------- 权限修改 ----------------

@Composable
fun ChmodDialog(
    file: File,
    current: String?,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var mode by remember { mutableStateOf("644") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SunColors.Surface4,
        shape = SunShapes.Dialog,
        title = { Text("修改权限", color = SunColors.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Medium) },
        text = {
            Column {
                Text(
                    current?.let { "当前 $it" } ?: file.name,
                    color = SunColors.TextTertiary,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace
                )
                Spacer(Modifier.height(10.dp))
                SunTextField(
                    value = mode,
                    onValueChange = { mode = it.filter { c -> c in '0'..'7' }.take(4) },
                    label = "八进制权限，如 644 / 755",
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(mode) },
                enabled = mode.length in 3..4
            ) { Text("应用", color = SunColors.Accent, fontSize = 13.sp) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = SunColors.TextSecondary, fontSize = 13.sp) }
        }
    )
}

/** 递归累加文件体积；目录项自身不计，遇到不可读目录直接跳过 */
private fun sizeTree(file: File, budget: IntArray = intArrayOf(20000)): Long {
    if (budget[0] <= 0) return 0L
    budget[0]--
    if (file.isFile) return file.length()
    val children = runCatching { file.listFiles() }.getOrNull() ?: return 0L
    var sum = 0L
    children.forEach { sum += sizeTree(it, budget) }
    return sum
}
