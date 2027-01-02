package com.suibian.sunfile.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.suibian.sunfile.data.SqliteInspector
import androidx.compose.foundation.text.BasicTextField
import com.suibian.sunfile.ui.theme.SunColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.File

/** Standalone local-file viewer; navigation/file-opening integration is deliberately external. */
@Composable
internal fun SqliteInspectorScreen(file: File, onClose: () -> Unit) {
    var entries by remember(file) { mutableStateOf<List<SqliteInspector.Entry>>(emptyList()) }
    var selected by remember(file) { mutableStateOf<SqliteInspector.Entry?>(null) }
    var pageIndex by remember(file) { mutableStateOf(0L) }
    var page by remember(file) { mutableStateOf<SqliteInspector.Page?>(null) }
    var revision by remember(file) { mutableStateOf<SqliteInspector.Revision?>(null) }
    var loading by remember(file) { mutableStateOf(true) }
    var error by remember(file) { mutableStateOf<String?>(null) }
    var retry by remember(file) { mutableIntStateOf(0) }
    var schema by remember(file) { mutableStateOf(false) }
    var sqlMode by remember(file) { mutableStateOf(false) }
    var sqlText by remember(file) { mutableStateOf("SELECT name, type FROM main.sqlite_master ORDER BY type, name") }
    var paramText by remember(file) { mutableStateOf("") }
    var queryResult by remember(file) { mutableStateOf<SqliteInspector.QueryResult?>(null) }
    var confirmWrite by remember(file) { mutableStateOf(false) }
    var writeRunning by remember(file) { mutableStateOf(false) }
    var writeResult by remember(file) { mutableStateOf<String?>(null) }
    var showHelp by remember(file) { mutableStateOf(false) }
    var editCell: EditCell? by remember(file) { mutableStateOf(null) }
    var editValue by remember(file) { mutableStateOf("") }
    var editSqlCell: EditCell? by remember(file) { mutableStateOf(null) }
    val coroutineScope = androidx.compose.runtime.rememberCoroutineScope()
    val horizontal = androidx.compose.runtime.key(file, selected, schema) { rememberScrollState() }

    fun back() {
        if (selected != null) {
            selected = null
            pageIndex = 0
            schema = false
        } else onClose()
    }
    BackHandler { back() }

    LaunchedEffect(file, selected, pageIndex, retry, sqlMode) {
        loading = true
        error = null
        page = null
        try {
            val target = selected
            if (sqlMode) {
                revision = SqliteInspector.revision(file)
            } else if (target == null) {
                revision = null
                val snapshot = SqliteInspector.entriesSnapshot(file)
                entries = snapshot.items
                revision = snapshot.revision
            } else page = SqliteInspector.page(file, target, pageIndex, revision)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = failure.message?.take(1000) ?: failure.javaClass.simpleName
        } finally {
            loading = false
        }
    }

    Column(Modifier.fillMaxSize().background(SunColors.Bg).safeDrawingPadding()) {
        Row(
            Modifier.fillMaxWidth().background(SunColors.TopBar).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = { back() }) { Text("返回", color = SunColors.Accent) }
            Column(Modifier.weight(1f)) {
                Text("SQLite 管理器", color = SunColors.TextPrimary, fontSize = 17.sp)
                Text(file.name, color = SunColors.TextSecondary, fontSize = 12.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            TextButton(onClick = { sqlMode = !sqlMode; queryResult = null }) { Text(if (sqlMode) "浏览表" else "SQL") }
            TextButton(onClick = { showHelp = true }) { Text("说明") }
        }
        Text(
            if (sqlMode) "单条SQL · 参数每行一项（NULL/TEXT:/INT:/REAL:/HEX:）" else "只读浏览 · 写入与DDL需确认 · 自动校验WAL修订",
            color = SunColors.TextTertiary, fontSize = 10.sp,
            modifier = Modifier.fillMaxWidth().background(SunColors.Surface1).padding(horizontal = 12.dp, vertical = 6.dp)
        )
        if (sqlMode) {
            androidx.compose.material3.OutlinedTextField(sqlText, { sqlText = it; queryResult = null },
                label = { Text("单条SQL（末尾可带分号）") }, modifier = Modifier.fillMaxWidth(), minLines = 3, maxLines = 6)
            androidx.compose.material3.OutlinedTextField(paramText, { paramText = it; queryResult = null },
                label = { Text("绑定参数：每行一项，前缀NULL/TEXT:/INT:/REAL:/HEX:") }, modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 5)
            Row {
                TextButton(enabled = !loading && !writeRunning, onClick = {
                    val parsed = SqliteInspector.parseParameters(paramText, SqliteInspector.placeholderCount(sqlText))
                    if (parsed.error != null) { error = parsed.error; return@TextButton }
                    loading = true; error = null
                    coroutineScope.launch {
                        try { queryResult = SqliteInspector.query(file, sqlText, parsed.args, SqliteInspector.revision(file)) }
                        catch (e: Exception) { error = e.message ?: "查询失败" }
                        finally { loading = false }
                    }
                }) { Text("只读查询") }
                TextButton(enabled = !loading && !writeRunning, onClick = { confirmWrite = true }) { Text("执行写入/DDL…", color = SunColors.Danger) }
            }
            writeResult?.let { Text(it, color = SunColors.TextSecondary, fontSize = 11.sp) }
            queryResult?.let { result ->
                Text("${result.affected} 行影响 · ${result.rows.size} 行结果" + if (result.truncated) "（达到展示上限，结果已截断）" else "", color = if (result.truncated) SunColors.Warning else SunColors.TextSecondary)
                LazyColumn(Modifier.weight(1f)) {
                    item { Row { result.columns.forEach { SqliteCell(it, header = true) } } }
                    items(result.rows.size) { row -> Row { result.rows[row].forEach { value -> Text(value, color = SunColors.TextPrimary, fontFamily = FontFamily.Monospace, fontSize = 12.sp, modifier = Modifier.width(220.dp).padding(8.dp)) } } }
                }
            } ?: Spacer(Modifier.weight(1f))
        } else selected?.let { entry ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (entry.type == "view") "视图" else "表", color = SunColors.TextTertiary, fontSize = 10.sp)
                    Text(entry.name, color = SunColors.TextPrimary, fontSize = 14.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                TextButton(onClick = { schema = !schema }) {
                    Text(if (schema) "数据" else "结构", color = SunColors.Accent)
                }
                TextButton(onClick = { retry++ }, enabled = !loading) {
                    Text("刷新", color = SunColors.Accent)
                }
            }
        }
        when {
            sqlMode -> Unit
            loading -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = SunColors.Accent)
            }
            error != null -> Column(Modifier.weight(1f).padding(16.dp)) {
                Text("无法读取数据库", color = SunColors.Danger, fontSize = 17.sp)
                Text(error.orEmpty(), color = SunColors.TextSecondary,
                    modifier = Modifier.padding(vertical = 8.dp))
                Text("文件可能损坏、被锁定、使用了加密或依赖不可用的 WAL/权限。不会改用读写模式。",
                    color = SunColors.TextSecondary, fontSize = 12.sp)
                TextButton(onClick = { retry++ }) { Text("重试", color = SunColors.Accent) }
                TextButton(onClick = { back() }) { Text("返回", color = SunColors.Accent) }
            }
            selected == null -> {
                Text("sqlite_master · 表 / 视图（${entries.size}）", color = SunColors.TextSecondary,
                    modifier = Modifier.padding(12.dp))
                if (entries.isEmpty()) Text("数据库中没有表或视图", color = SunColors.TextSecondary,
                    modifier = Modifier.padding(12.dp))
                LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(entries, key = { it.type + ":" + it.name }) { entry ->
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(SunColors.Surface1).clickable {
                            pageIndex = 0
                            schema = false
                            selected = entry
                        }.padding(horizontal = 12.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(entry.name, color = SunColors.TextPrimary, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(if (entry.type == "view") "视图" else "表", color = SunColors.TextTertiary, fontSize = 11.sp)
                            }
                            Text(if (entry.type == "view") "VIEW" else "TABLE", color = SunColors.Accent, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                        }
                    }
                }
            }
            else -> page?.let { loaded ->
                Text(
                    (if (loaded.columns.isEmpty()) "表/视图没有可浏览的普通列（可能是虚表结构或空视图）。" else
                    "${loaded.totalColumns} 列；最多显示前 64 列。文本最多 1024 字符；BLOB 仅显示字节数。") +
                        "\n分页不排序；每页读取前后校验数据库/WAL/SHM修订，发现扫描/读取期间变化会丢弃此页并要求刷新。超过8MiB文件只对前缀计算指纹；跨页不是事务快照，页间外部写入仍可能移动/重复记录。", 
                    color = SunColors.TextSecondary, fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
                if (schema) {
                    LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                        items(loaded.columns, key = { it.ordinal }) { column ->
                            Column(Modifier.fillMaxWidth().padding(12.dp)) {
                                Text("${column.ordinal + 1}. ${column.name}", color = SunColors.TextPrimary,
                                    maxLines = 3, overflow = TextOverflow.Ellipsis)
                                Text(
                                    "类型：${column.declaredType.ifEmpty { "未声明" }} · " +
                                        "NOT NULL：${column.notNull} · PK：${column.primaryKeyOrder}" +
                                        "\n默认值：${column.defaultValue ?: "无"}",
                                    color = SunColors.TextSecondary, fontSize = 12.sp
                                )
                            }
                        }
                    }
                } else {
                    Column(Modifier.weight(1f).horizontalScroll(horizontal)) {
                        Row(Modifier.background(SunColors.Surface2)) {
                            loaded.columns.forEach { SqliteCell(it.name, header = true) }
                        }
                        LazyColumn {
                            items(loaded.rows.size) { rowIndex ->
                                Row(Modifier.background(
                                    if (rowIndex % 2 == 0) SunColors.Surface1 else SunColors.Bg
                                )) {
                                    loaded.rows[rowIndex].forEachIndexed { colIndex, value ->
                                        val col = loaded.columns[colIndex]
                                        val key = loaded.rowKeys.getOrNull(rowIndex)?.parts?.singleOrNull()
                                        val original = loaded.cellValues.getOrNull(rowIndex)?.getOrNull(colIndex)
                                        SqliteCell(value, onClick = if (selected?.type == "table" && key != null && original != null && col.primaryKeyOrder == 0) ({ editValue = (original as? SqliteInspector.SqlArg.Text)?.value.orEmpty(); editCell = EditCell(col, key, original) }) else null)
                                    }
                                }
                            }
                            if (loaded.rows.isEmpty()) item {
                                Text(if (loaded.columns.isEmpty()) "没有可呈现列" else "此页没有记录", color = SunColors.TextSecondary,
                                    modifier = Modifier.padding(12.dp))
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { pageIndex-- }, enabled = pageIndex > 0 && !loading) {
                        Text("上一页", color = SunColors.Accent)
                    }
                    Text("第 ${loaded.index + 1} 页 · ${loaded.rows.size}/50",
                        color = SunColors.TextSecondary, fontSize = 12.sp)
                    TextButton(onClick = { pageIndex++ }, enabled = loaded.hasNext && !loading) {
                        Text("下一页", color = SunColors.Accent)
                    }
                }
            }
        }
    }
    if (showHelp) AlertDialog(
        onDismissRequest = { showHelp = false }, shape = RoundedCornerShape(4.dp),
        title = { Text("SQLite 管理器说明") },
        text = { Text("表与视图默认以 OPEN_READONLY 浏览；写入和任意单条SQL（DDL/DML）必须显式确认后打开读写事务。每次只允许一条语句，绑定参数每行一项：NULL、TEXT:、INT:、REAL:、HEX:。\n\nAndroid 可能访问或创建 WAL/SHM 辅助文件；写入前不自动备份数据库，也不能承诺进程崩溃或断电期间的完整恢复。") },
        confirmButton = { TextButton(onClick = { showHelp = false }) { Text("关闭") } }
    )
    editCell?.let { edit ->
        val column = edit.column
        val keyColumn = edit.key.name
        val keyValue = edit.key.value
        AlertDialog(
            onDismissRequest = { editCell = null },
            title = { Text("编辑 ${column.name}") },
            text = { Column {
                Text("按主键列 $keyColumn 定位，提交前仍需单独确认写入。空文本保存为空字符串；NULL 可在 SQL 参数编辑器中设置。",  color = SunColors.TextSecondary, fontSize = 12.sp)
                androidx.compose.material3.OutlinedTextField(editValue, { editValue = it }, label = { Text("新值") }, modifier = Modifier.fillMaxWidth())
            } },
            confirmButton = { TextButton(onClick = { editCell = null; editSqlCell = edit }) { Text("继续确认") } },
            dismissButton = { TextButton(onClick = { editCell = null }) { Text("取消") } }
        )
    }
    editSqlCell?.let { edit ->
        val column = edit.column.name
        val keyColumn = edit.key.name
        val keyValue = edit.key.value
        AlertDialog(
            onDismissRequest = { editSqlCell = null },
            title = { Text("确认更新单元格？") },
            text = { Text("目标：${selected?.name}.$column\n主键定位：$keyColumn = $keyValue\n新值：$editValue\n将执行绑定参数 UPDATE 事务。", color = SunColors.TextSecondary) },
            confirmButton = { TextButton(enabled = !writeRunning, onClick = {
                val expected = revision ?: SqliteInspector.revision(file)
                writeRunning = true
                coroutineScope.launch {
                    try {
                        val result = SqliteInspector.updateCell(file, selected?.name.orEmpty(), column, SqliteInspector.SqlArg.Text(editValue), keyColumn, edit.key.argument, edit.originalValue, expected, true)
                        revision = result.revision; retry++; writeResult = "更新成功；影响 ${result.affected} 行。"
                    } catch (e: Exception) { writeResult = "更新失败并回滚：${e.message}" }
                    finally { writeRunning = false; editSqlCell = null }
                }
            }) { Text("授权并更新", color = SunColors.Danger) } },
            dismissButton = { TextButton(onClick = { editSqlCell = null }) { Text("取消") } }
        )
    }
    if (confirmWrite) {
        AlertDialog(
            onDismissRequest = { if (!writeRunning) confirmWrite = false },
            title = { Text("确认执行任意SQL写入？") },
            text = { Text("即将以读写事务执行以下单条SQL及绑定参数。DDL/DML可能永久改变或删除数据；不会自动备份数据库文件。请确认已另行备份。\n\n$sqlText\n\n绑定参数：${paramText.take(1000)}") },
            confirmButton = {
                TextButton(enabled = !writeRunning, onClick = {
                    val parsed = SqliteInspector.parseParameters(paramText, SqliteInspector.placeholderCount(sqlText))
                    if (parsed.error != null) { error = parsed.error; confirmWrite = false; return@TextButton }
                    val expected = revision ?: SqliteInspector.revision(file)
                    writeRunning = true
                    coroutineScope.launch {
                        try {
                            val result = SqliteInspector.executeSql(file, sqlText, parsed.args, expected, explicitlyConfirmed = true)
                            revision = result.revision
                            writeResult = "执行成功；报告影响行数 ${result.affected}。数据库/WAL可能已变化。"
                            queryResult = null
                        } catch (e: Exception) { writeResult = "执行失败并回滚（如事务已打开）：${e.message}" }
                        finally { writeRunning = false; confirmWrite = false }
                    }
                }) { Text(if (writeRunning) "事务中…" else "确认不可逆写入", color = SunColors.Danger) }
            },
            dismissButton = { TextButton(enabled = !writeRunning, onClick = { confirmWrite = false }) { Text("取消") } }
        )
    }
}

internal data class EditCell(val column: SqliteInspector.Column, val key: SqliteInspector.KeyPart, val originalValue: SqliteInspector.SqlArg)


@Composable
internal fun SqliteCell(value: String, header: Boolean = false, onClick: (() -> Unit)? = null) {
    Text(value, color = if (header) SunColors.Accent else SunColors.TextPrimary,
        fontFamily = FontFamily.Monospace, fontSize = 12.sp,
        modifier = Modifier.width(220.dp).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(8.dp))
}
