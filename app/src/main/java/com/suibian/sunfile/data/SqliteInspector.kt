package com.suibian.sunfile.data

import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext

/** Local SQLite inspector/editor. Read operations are read-only; writes open RW only after explicit confirmation. */
internal object SqliteInspector {
    const val PAGE_SIZE = 50
    const val MAX_COLUMNS = 64
    const val MAX_TOTAL_COLUMNS = 4096
    const val MAX_TEXT = 1024
    const val MAX_SQL_CHARS = 64 * 1024
    const val MAX_PARAMS = 512
    const val MAX_RESULT_ROWS = 500
    const val MAX_RESULT_CELLS = 16_000

    internal fun pageOffset(index: Long): Long { require(index >= 0 && index <= Long.MAX_VALUE / PAGE_SIZE); return index * PAGE_SIZE }
    internal fun checkedTotalColumns(value: Int): Int { require(value in 0..MAX_TOTAL_COLUMNS); return value }
    internal fun quoteIdentifier(name: String): String { require('\u0000' !in name); return "\"${name.replace("\"", "\"\"")}\"" }
    internal fun truncate(value: String): String = if (value.length > MAX_TEXT) value.take(MAX_TEXT) + "… [已截断]" else value

    data class Entry(val name: String, val type: String)
    data class Column(val ordinal: Int, val name: String, val declaredType: String, val notNull: Boolean, val defaultValue: String?, val primaryKeyOrder: Int)
    data class Revision(val main: Stamp, val wal: Stamp?, val shm: Stamp?)
    data class Stamp(val exists: Boolean, val length: Long, val modified: Long, val key: String?, val prefixHash: String?, val fingerprintComplete: Boolean)
    data class KeyPart(val name: String, val type: String, val value: String, val argument: SqlArg = SqlArg.Text(value))
    data class RowKey(val parts: List<KeyPart>)
    data class Page(val columns: List<Column>, val totalColumns: Int, val rows: List<List<String>>, val rowKeys: List<RowKey?> = emptyList(), val cellValues: List<List<SqlArg>> = emptyList(), val index: Long = 0, val hasNext: Boolean = false, val revision: Revision = Revision(Stamp(false, 0, 0, null, null, false), null, null))
    data class Entries(val items: List<Entry>, val revision: Revision)
    data class QueryResult(val columns: List<String>, val rows: List<List<String>>, val affected: Int, val truncated: Boolean, val revision: Revision)
    data class ParameterParse(val args: List<SqlArg>, val error: String?)
    sealed interface SqlArg { data object Null : SqlArg; data class Text(val value: String) : SqlArg; data class Integer(val value: Long) : SqlArg; data class Real(val value: Double) : SqlArg; data class BlobHex(val value: String) : SqlArg }
    data class MutationResult(val affected: Int, val revision: Revision)

    private fun stamp(file: File): Stamp = runCatching {
        val attrs = java.nio.file.Files.readAttributes(file.toPath(), java.nio.file.attribute.BasicFileAttributes::class.java, java.nio.file.LinkOption.NOFOLLOW_LINKS)
        val max = 8L * 1024 * 1024; val complete = attrs.size() <= max
        val hash = if (!attrs.isRegularFile || attrs.size() == 0L) null else {
            val md = java.security.MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input -> val buffer = ByteArray(65536); var remaining = minOf(attrs.size(), max); while (remaining > 0) { val n = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt()); require(n > 0); md.update(buffer,0,n); remaining -= n } }
            md.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
        }
        val after = java.nio.file.Files.readAttributes(file.toPath(), java.nio.file.attribute.BasicFileAttributes::class.java, java.nio.file.LinkOption.NOFOLLOW_LINKS)
        Stamp(true, attrs.size(), attrs.lastModifiedTime().toMillis(), attrs.fileKey()?.toString(), hash, complete && attrs.size() == after.size() && attrs.fileKey() == after.fileKey())
    }.getOrElse { Stamp(file.exists(), file.length().coerceAtLeast(0), file.lastModified(), null, null, false) }

    fun revision(file: File) = Revision(stamp(file), stamp(File(file.path + "-wal")), stamp(File(file.path + "-shm")))

    private fun open(file: File, writable: Boolean = false): SQLiteDatabase {
        val normalized = file.absoluteFile.normalize(); val attrs = java.nio.file.Files.readAttributes(normalized.toPath(), java.nio.file.attribute.BasicFileAttributes::class.java, java.nio.file.LinkOption.NOFOLLOW_LINKS)
        require(attrs.isRegularFile && !attrs.isSymbolicLink && normalized == file.canonicalFile) { "拒绝链接或非普通SQLite文件" }
        val db = SQLiteDatabase.openDatabase(file.absolutePath, null, if (writable) SQLiteDatabase.OPEN_READWRITE else SQLiteDatabase.OPEN_READONLY)
        return try {
            val after = java.nio.file.Files.readAttributes(normalized.toPath(), java.nio.file.attribute.BasicFileAttributes::class.java, java.nio.file.LinkOption.NOFOLLOW_LINKS)
            require(after.isRegularFile && after.fileKey() == attrs.fileKey()) { "SQLite路径在打开期间变化" }; db
        } catch (e: Throwable) { runCatching { db.close() }; throw e }
    }

    suspend fun entriesSnapshot(file: File): Entries = withContext(Dispatchers.IO) {
        val before = revision(file)
        val items = open(file).use { db -> db.rawQuery("SELECT name,type FROM main.sqlite_master WHERE type IN ('table','view') ORDER BY type,name COLLATE NOCASE,name", null).use { c -> buildList { while (c.moveToNext()) { coroutineContext.ensureActive(); add(Entry(c.getString(0), c.getString(1))) } } } }
        check(revision(file) == before) { "数据库/WAL/SHM读取期间变化" }; Entries(items, before)
    }

    suspend fun page(file: File, entry: Entry, index: Long, expectedRevision: Revision? = null): Page = withContext(Dispatchers.IO) {
        val offset = pageOffset(index); val before = revision(file); if (expectedRevision != null) check(before == expectedRevision) { "数据库/WAL/SHM变化，请刷新" }
        open(file).use { db ->
            db.rawQuery("SELECT 1 FROM main.sqlite_master WHERE name=? AND type=? LIMIT 1", arrayOf(entry.name, entry.type)).use { check(it.moveToFirst()) { "表/视图不存在" } }
            val cols = mutableListOf<Column>(); var total = 0
            db.rawQuery("PRAGMA main.table_info(${quoteIdentifier(entry.name)})", null).use { c -> while (c.moveToNext()) { coroutineContext.ensureActive(); total++; checkedTotalColumns(total); if (cols.size < MAX_COLUMNS) cols += Column(c.getInt(0),c.getString(1),truncate(c.getString(2).orEmpty()),c.getInt(3)!=0,if(c.isNull(4)) null else truncate(c.getString(4)),c.getInt(5)) } }
            if (cols.isEmpty()) { check(revision(file)==before); return@withContext Page(emptyList(),total,emptyList(),index=index,revision=before) }
            val projection = cols.joinToString(",") { col -> "t.${quoteIdentifier(col.name)}" }
            val rawRows = db.rawQuery("SELECT $projection FROM main.${quoteIdentifier(entry.name)} AS t LIMIT ? OFFSET ?", arrayOf((PAGE_SIZE+1).toString(),offset.toString())).use { c -> buildList { while(c.moveToNext()) { coroutineContext.ensureActive(); add(List(cols.size) { i -> readArg(c, i) }) } } }
            val rows = rawRows.map { row -> row.map(::displayArg) }
            val keyColumn = cols.singleOrNull { it.primaryKeyOrder > 0 }
            val keys = if (entry.type == "table" && keyColumn != null) rawRows.take(PAGE_SIZE).map { row -> row.getOrNull(keyColumn.ordinal)?.takeUnless { it == SqlArg.Null }?.let { RowKey(listOf(KeyPart(keyColumn.name, keyColumn.declaredType, displayArg(it), it))) } } else emptyList()
            check(revision(file)==before) { "数据库/WAL/SHM读取期间变化，请刷新" }
            Page(cols,total,rows.take(PAGE_SIZE),rowKeys=keys,cellValues=rawRows.take(PAGE_SIZE),index=index,hasNext=rows.size>PAGE_SIZE,revision=before)
        }
    }

    private fun readArg(cursor: android.database.Cursor, index: Int): SqlArg = when (cursor.getType(index)) {
        android.database.Cursor.FIELD_TYPE_NULL -> SqlArg.Null
        android.database.Cursor.FIELD_TYPE_INTEGER -> SqlArg.Integer(cursor.getLong(index))
        android.database.Cursor.FIELD_TYPE_FLOAT -> SqlArg.Real(cursor.getDouble(index))
        android.database.Cursor.FIELD_TYPE_BLOB -> SqlArg.BlobHex(cursor.getBlob(index).joinToString("") { "%02x".format(it.toInt() and 255) })
        else -> SqlArg.Text(cursor.getString(index).orEmpty())
    }

    private fun displayArg(arg: SqlArg): String = when (arg) {
        SqlArg.Null -> "NULL"
        is SqlArg.Text -> truncate(arg.value)
        is SqlArg.Integer -> arg.value.toString()
        is SqlArg.Real -> arg.value.toString()
        is SqlArg.BlobHex -> "[BLOB ${arg.value.length / 2} bytes]"
    }

    /** Exactly one prepared statement; SQL text is never concatenated with parameter values. */
    private fun typedQuery(db: SQLiteDatabase, sql: String, args: List<SqlArg>): android.database.Cursor =
        db.rawQueryWithFactory({ dbObj, driver, editTable, query ->
            args.forEachIndexed { index, arg ->
                when (arg) {
                    SqlArg.Null -> query.bindNull(index + 1)
                    is SqlArg.Text -> query.bindString(index + 1, arg.value)
                    is SqlArg.Integer -> query.bindLong(index + 1, arg.value)
                    is SqlArg.Real -> { require(arg.value.isFinite()); query.bindDouble(index + 1, arg.value) }
                    is SqlArg.BlobHex -> {
                        val hex = arg.value
                        require(hex.length % 2 == 0 && hex.length <= 2 * MAX_TEXT * 1024 && hex.all { it.digitToIntOrNull(16) != null })
                        query.bindBlob(index + 1, ByteArray(hex.length / 2) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() })
                    }
                }
            }
            android.database.sqlite.SQLiteCursor(dbObj, driver, editTable.orEmpty(), query)
        }, sql, emptyArray<String>())

    private fun bind(stmt: android.database.sqlite.SQLiteStatement, index: Int, arg: SqlArg) {
        when (arg) {
            SqlArg.Null -> stmt.bindNull(index)
            is SqlArg.Text -> stmt.bindString(index, arg.value)
            is SqlArg.Integer -> stmt.bindLong(index, arg.value)
            is SqlArg.Real -> { require(arg.value.isFinite()); stmt.bindDouble(index, arg.value) }
            is SqlArg.BlobHex -> {
                val hex = arg.value
                require(hex.length % 2 == 0 && hex.length <= 2 * MAX_TEXT * 1024 && hex.all { it.digitToIntOrNull(16) != null }) { "BLOB十六进制内容长度无效" }
                val bytes = ByteArray(hex.length / 2) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
                stmt.bindBlob(index, bytes)
            }
        }
    }

    suspend fun query(file: File, sql: String, args: List<SqlArg>, expected: Revision): QueryResult = withContext(Dispatchers.IO) {
        require(validateSql(sql,args.size) == SqlKind.READ_ONLY) { "只读查询仅允许 SELECT、EXPLAIN 或 VALUES；写操作必须走显式授权事务" }
        check(revision(file)==expected) { "数据库/WAL/SHM变化，请刷新后重试" }
        open(file).use { db ->
            typedQuery(db, sql, args).use { c ->
                val cols = c.columnNames.toList(); require(cols.size <= MAX_COLUMNS) { "结果列超过$MAX_COLUMNS" }
                val rows = ArrayList<List<String>>(); var cells = 0
                while (rows.size < MAX_RESULT_ROWS && cells + cols.size <= MAX_RESULT_CELLS && c.moveToNext()) {
                    coroutineContext.ensureActive(); cells += cols.size
                    rows += List(cols.size) { col -> if (c.isNull(col)) "NULL" else truncate(c.getString(col).orEmpty()) }
                }
                val truncated = if (rows.size == MAX_RESULT_ROWS || cells + cols.size > MAX_RESULT_CELLS) c.moveToNext() else false
                check(revision(file)==expected) { "查询期间数据库/WAL/SHM变化；结果已丢弃" }
                QueryResult(cols,rows,0,truncated,revision(file))
            }
        }
    }

    /** Explicitly confirmed arbitrary single-statement SQL, including DDL/DML. */
    suspend fun executeSql(file: File, sql: String, args: List<SqlArg>, expected: Revision, explicitlyConfirmed: Boolean, expectedAffected: Int? = null): MutationResult = withContext(Dispatchers.IO) {
        require(explicitlyConfirmed) { "必须先确认写入" }; validateSql(sql,args.size)
        val affected = open(file, writable=true).use { db ->
            check(revision(file) == expected) { "数据库/WAL/SHM变化，请重新预览" }
            db.beginTransaction()
            try {
                val stmt = db.compileStatement(sql)
                args.forEachIndexed { i,v -> bind(stmt, i + 1, v) }
                stmt.execute() // exactly once; supports DDL and DML
                val count = db.rawQuery("SELECT changes()", null).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
                if (expectedAffected != null) check(count == expectedAffected) { "写入影响行数与预期不符（${count} != $expectedAffected）" }
                db.setTransactionSuccessful()
                count
            } finally { db.endTransaction() }
        }
        MutationResult(affected, revision(file))
    }

    suspend fun updateCell(file: File, table: String, column: String, value: SqlArg, keyColumn: String, keyValue: SqlArg, originalValue: SqlArg, expected: Revision, confirmed: Boolean): MutationResult {
        require(confirmed) { "必须先确认写入" }
        require(table.isNotBlank() && column.isNotBlank() && keyColumn.isNotBlank())
        val sql = "UPDATE main.${quoteIdentifier(table)} SET ${quoteIdentifier(column)}=? WHERE ${quoteIdentifier(keyColumn)}=? AND ${quoteIdentifier(column)} IS ?"
        return executeSql(file, sql, listOf(value, keyValue, originalValue), expected, true, expectedAffected = 1)
    }

    internal fun parseParameters(raw: String, expected: Int): ParameterParse {
        if (raw.length > MAX_TEXT * MAX_PARAMS) return ParameterParse(emptyList(), "参数文本超过安全上限")
        if (expected !in 0..MAX_PARAMS) return ParameterParse(emptyList(), "参数数目超过安全上限")
        if (expected == 0) return ParameterParse(emptyList(), null)
        val fields = raw.split('\n')
        if (fields.size != expected) return ParameterParse(emptyList(), "每行一个绑定参数，当前期望 $expected 行，得到 ${fields.size} 行")
        val args = fields.map { line ->
            when {
                line == "NULL" -> SqlArg.Null
                line.startsWith("INT:") -> line.substringAfter(':').trim().toLongOrNull()?.let(SqlArg::Integer)
                    ?: return ParameterParse(emptyList(), "整数参数无效")
                line.startsWith("REAL:") -> line.substringAfter(':').trim().toDoubleOrNull()?.takeIf { it.isFinite() }?.let(SqlArg::Real)
                    ?: return ParameterParse(emptyList(), "浮点参数无效")
                line.startsWith("HEX:") -> {
                    val hex = line.substringAfter(':').trim()
                    if (hex.length % 2 != 0 || hex.length > 2 * MAX_TEXT * 1024 || hex.any { it.digitToIntOrNull(16) == null })
                        return ParameterParse(emptyList(), "HEX参数必须是有限偶数位十六进制")
                    SqlArg.BlobHex(hex)
                }
                else -> SqlArg.Text(line.removePrefix("TEXT:"))
            }
        }
        return ParameterParse(args, null)
    }

    internal enum class SqlKind { READ_ONLY, WRITE }

    /** Lex SQL enough to ignore quoted/comment text and reject a second statement. */
    internal fun placeholderCount(sql: String): Int {
        require(sql.length <= MAX_SQL_CHARS && '\u0000' !in sql) { "SQL为空或超过64KiB" }
        var i = 0; var count = 0
        while (i < sql.length) {
            val ch = sql[i]
            if (ch == '-' && sql.getOrNull(i + 1) == '-') { i += 2; while (i < sql.length && sql[i] != '\n' && sql[i] != '\r') i++; continue }
            if (ch == '/' && sql.getOrNull(i + 1) == '*') { i += 2; val close = sql.indexOf("*/", i); if (close < 0) throw IllegalArgumentException("SQL注释未闭合"); i = close + 2; continue }
            if (ch == '\'' || ch == '"' || ch == '`' || ch == '[') { val end = if (ch == '[') ']' else ch; i++; var closed = false; while (i < sql.length) { if (sql[i] == end) { if (end != ']' && sql.getOrNull(i + 1) == end) i += 2 else { i++; closed = true; break } } else i++ }; require(closed) { "SQL引号未闭合" }; continue }
            if (ch == '?') count++
            i++
        }
        return count
    }

    internal fun validateSql(sql: String, count: Int): SqlKind {
        require(sql.length in 1..MAX_SQL_CHARS && '\u0000' !in sql) { "SQL为空或超过64KiB" }
        require(count in 0..MAX_PARAMS) { "绑定参数超过上限" }
        require(sql.none { it.code < 0x20 && it.code !in intArrayOf(10, 13, 9) }) { "SQL包含控制字符" }
        var i = 0; var placeholders = 0; var ended = false
        val first = StringBuilder()
        var firstDone = false
        var depth = 0
        val topLevelWords = mutableListOf<String>()
        val word = StringBuilder()
        fun flushWord() { if (word.isNotEmpty()) { if (depth == 0) topLevelWords += word.toString().uppercase(); word.setLength(0) } }
        while (i < sql.length) {
            val ch = sql[i]
            if (ch == '-' && sql.getOrNull(i + 1) == '-') { flushWord(); i += 2; while (i < sql.length && sql[i] != '\n' && sql[i] != '\r') i++; continue }
            if (ch == '/' && sql.getOrNull(i + 1) == '*') { flushWord(); i += 2; val close = sql.indexOf("*/", i); require(close >= 0) { "SQL注释未闭合" }; i = close + 2; continue }
            if (ch == '\'' || ch == '"' || ch == '`' || ch == '[') {
                flushWord()
                val closeChar = if (ch == '[') ']' else ch; i++
                while (i < sql.length) { if (sql[i] == closeChar) { if (sql.getOrNull(i + 1) == closeChar && closeChar != ']') i += 2 else { i++; break } } else i++ }
                require(i <= sql.length && (i > 0 && sql[i - 1] == closeChar)) { "SQL引号未闭合" }; continue
            }
            if (ch == ';' && depth == 0) { flushWord(); ended = true; i++; continue }
            if (ended && !ch.isWhitespace()) throw IllegalArgumentException("一次只允许执行一条SQL语句")
            if (ch == '(') { flushWord(); depth++ } else if (ch == ')') { flushWord(); depth--; require(depth >= 0) { "SQL括号不匹配" } }
            if (ch.isLetterOrDigit() || ch == '_') word.append(ch) else flushWord()
            if (ch == '?') placeholders++
            if (!firstDone) {
                if (ch.isLetter()) first.append(ch) else if (first.isNotEmpty()) firstDone = true
            }
            i++
        }
        require(placeholders == count) { "占位符数量($placeholders)与绑定参数数量($count)不一致" }
        flushWord()
        require(depth == 0) { "SQL括号不匹配" }
        val token = topLevelWords.firstOrNull().orEmpty()
        require(token.isNotEmpty()) { "SQL为空" }
        require(token in setOf("SELECT", "EXPLAIN", "VALUES", "INSERT", "UPDATE", "DELETE", "REPLACE", "CREATE", "ALTER", "DROP", "VACUUM", "REINDEX", "ANALYZE", "PRAGMA", "WITH")) { "不支持的SQL语句类型" }
        val writeWords = setOf("INSERT", "UPDATE", "DELETE", "REPLACE")
        val withHasWrite = token == "WITH" && topLevelWords.drop(1).any { it in writeWords }
        val readOnly = token in setOf("SELECT", "EXPLAIN", "VALUES") || (token == "WITH" && !withHasWrite)
        if (readOnly) require(topLevelWords.none { it in setOf("INSERT", "UPDATE", "DELETE", "REPLACE", "PRAGMA", "ATTACH", "DETACH") || it.startsWith("LOAD_EXTENSION") }) { "只读查询包含不允许的顶层操作" }
        return if (readOnly) SqlKind.READ_ONLY else SqlKind.WRITE
    }

}
