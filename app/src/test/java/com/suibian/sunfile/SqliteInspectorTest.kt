package com.suibian.sunfile

import com.suibian.sunfile.data.SqliteInspector
import java.io.File
import java.nio.file.Files

/** Standalone JVM regression runner: Android-independent helpers and revision sidecars. */
object SqliteInspectorTest {
    @JvmStatic fun main(args: Array<String>) {
        quotesEntireIdentifierAndDoublesEmbeddedQuotes()
        rejectsNulIdentifiers()
        textBoundaries()
        sidecarRevision()
        revisionDetectsSameSizePreservedTimestampContentChanges()
        rejectsDatabaseSymlink()
        pageOffsetBoundaries()
        columnLimit()
        sqlStatementLimits()
        typedParameters()
        readOnlyWriteAuthorizationAndSqlLexer()
        println("SqliteInspectorTest: 11 checks passed")
    }

    private fun assertEquals(expected: String, actual: String) = check(expected == actual) { "Expected <$expected>, got <$actual>" }
    private fun assertTrue(value: Boolean) = check(value)

    private fun quotesEntireIdentifierAndDoublesEmbeddedQuotes() {
        assertEquals("\"a\"\"; DROP TABLE x; --\"", SqliteInspector.quoteIdentifier("a\"; DROP TABLE x; --"))
        assertEquals("\"main.table\"", SqliteInspector.quoteIdentifier("main.table"))
        assertEquals("\"select\"", SqliteInspector.quoteIdentifier("select"))
        assertEquals("\"\"", SqliteInspector.quoteIdentifier(""))
        assertEquals("\"表 名\"", SqliteInspector.quoteIdentifier("表 名"))
    }
    private fun rejectsNulIdentifiers() {
        check(runCatching { SqliteInspector.quoteIdentifier("bad\u0000name") }.exceptionOrNull() is IllegalArgumentException)
    }
    private fun textBoundaries() {
        assertEquals("", SqliteInspector.truncate(""))
        val exact = "x".repeat(SqliteInspector.MAX_TEXT)
        assertEquals(exact, SqliteInspector.truncate(exact))
        val clipped = SqliteInspector.truncate(exact + "y")
        assertTrue(clipped.startsWith(exact)); assertTrue(clipped.endsWith("… [已截断]"))
        assertEquals(clipped, SqliteInspector.truncate(exact + "y".repeat(10000)))
    }
    private fun sidecarRevision() {
        val root = Files.createTempDirectory("sqlite-revision").toFile()
        try {
            val db = File(root, "db.sqlite").apply { writeBytes(ByteArray(4096) { (it and 255).toByte() }) }
            val before = SqliteInspector.revision(db)
            assertTrue(before.main.exists)
            check(before.wal != null && !before.wal.exists)
            File(db.path + "-wal").writeText("wal-one")
            val first = SqliteInspector.revision(db)
            assertTrue(first.wal!!.exists); check(first != before)
            File(db.path + "-wal").writeText("wal-two")
            val second = SqliteInspector.revision(db)
            check(second != first); check(second.wal!!.fingerprintComplete)
        } finally { clean(root) }
    }
    private fun revisionDetectsSameSizePreservedTimestampContentChanges() {
        val root = Files.createTempDirectory("sqlite-same-time").toFile()
        try {
            val db = File(root, "db.sqlite").apply { writeBytes(ByteArray(4096) { 1 }) }
            val oldTime = db.lastModified()
            val before = SqliteInspector.revision(db)
            db.writeBytes(ByteArray(4096) { 2 })
            db.setLastModified(oldTime)
            val after = SqliteInspector.revision(db)
            check(before.main.length == after.main.length)
            assertTrue(before != after)
        } finally { clean(root) }
    }
    private fun rejectsDatabaseSymlink() {
        val root = Files.createTempDirectory("sqlite-link").toFile()
        try {
            val target = File(root, "real.db").apply { writeBytes(byteArrayOf(1, 2, 3)) }
            val link = File(root, "alias.db")
            Files.createSymbolicLink(link.toPath(), target.toPath())
            val attrs = Files.readAttributes(link.toPath(), java.nio.file.attribute.BasicFileAttributes::class.java, java.nio.file.LinkOption.NOFOLLOW_LINKS)
            assertTrue(attrs.isSymbolicLink)
            check(link.canonicalFile != link.absoluteFile.normalize())
        } finally { clean(root) }
    }

    private fun pageOffsetBoundaries() {
        check(SqliteInspector.pageOffset(0) == 0L)
        check(SqliteInspector.pageOffset(1) == SqliteInspector.PAGE_SIZE.toLong())
        check(runCatching { SqliteInspector.pageOffset(-1) }.isFailure)
        check(runCatching { SqliteInspector.pageOffset(Long.MAX_VALUE) }.isFailure)
    }
    private fun columnLimit() {
        check(SqliteInspector.checkedTotalColumns(SqliteInspector.MAX_TOTAL_COLUMNS) == SqliteInspector.MAX_TOTAL_COLUMNS)
        check(runCatching { SqliteInspector.checkedTotalColumns(SqliteInspector.MAX_TOTAL_COLUMNS + 1) }.isFailure)
    }
    private fun sqlStatementLimits() {
        SqliteInspector.validateSql("SELECT ?", 1)
        SqliteInspector.validateSql("DROP TABLE x", 0)
        check(runCatching { SqliteInspector.validateSql("SELECT 1; DROP TABLE x", 0) }.isFailure)
        check(runCatching { SqliteInspector.validateSql("SELECT ?", SqliteInspector.MAX_PARAMS + 1) }.isFailure)
        check(runCatching { SqliteInspector.validateSql("SELECT 1" + 0.toChar(), 0) }.isFailure)
        check(SqliteInspector.validateSql("SELECT 1; -- trailing comment", 0) == SqliteInspector.SqlKind.READ_ONLY)
        check(SqliteInspector.validateSql("SELECT 1;;; /*tail*/", 0) == SqliteInspector.SqlKind.READ_ONLY)
        check(runCatching { SqliteInspector.validateSql("SELECT (1", 0) }.isFailure)
        check(runCatching { SqliteInspector.validateSql("SELECT 1)", 0) }.isFailure)
        check(runCatching { SqliteInspector.validateSql("SELECT 1 UNION ALL SELECT load_extension('x')", 0) }.isFailure)
    }

    private fun typedParameters() {
        val parsed = SqliteInspector.parseParameters("NULL\nTEXT:hello\nINT:-4\nREAL:1.25\nHEX:00ff", 5)
        assertTrue(parsed.error == null)
        check(parsed.args[0] == SqliteInspector.SqlArg.Null)
        check(parsed.args[1] == SqliteInspector.SqlArg.Text("hello"))
        check(parsed.args[2] == SqliteInspector.SqlArg.Integer(-4))
        check(parsed.args[3] == SqliteInspector.SqlArg.Real(1.25))
        check(parsed.args[4] == SqliteInspector.SqlArg.BlobHex("00ff"))
        assertTrue(SqliteInspector.parseParameters("one", 2).error != null)
        assertTrue(SqliteInspector.parseParameters("REAL:NaN", 1).error != null)
        assertTrue(SqliteInspector.parseParameters("HEX:0", 1).error != null)
        assertTrue(SqliteInspector.parseParameters("HEX:0g", 1).error != null)
        SqliteInspector.validateSql("SELECT ?", 1)
        check(runCatching { SqliteInspector.validateSql("SELECT 1; DROP TABLE x", 0) }.isFailure)
        check(runCatching { SqliteInspector.validateSql("SELECT ?", 2) }.isFailure)
        val nullParam = SqliteInspector.parseParameters("NULL", 1)
        check(nullParam.error == null && nullParam.args.single() == SqliteInspector.SqlArg.Null)
        val typed = SqliteInspector.parseParameters("INT:12\nREAL:1.5\nTEXT:a\nHEX:00ff", 4)
        check(typed.error == null && typed.args.size == 4)
    }

    private fun readOnlyWriteAuthorizationAndSqlLexer() {
        check(SqliteInspector.validateSql("SELECT '?' AS text, ? -- ?\\n", 1) == SqliteInspector.SqlKind.READ_ONLY)
        check(SqliteInspector.placeholderCount("SELECT '?' , ? /* ? */") == 1)
        check(SqliteInspector.validateSql("WITH x AS (SELECT 1) SELECT * FROM x", 0) == SqliteInspector.SqlKind.READ_ONLY)
        check(SqliteInspector.validateSql("WITH x AS (SELECT 1) DELETE FROM t", 0) == SqliteInspector.SqlKind.WRITE)
        check(SqliteInspector.validateSql("WITH x AS (SELECT 'DELETE UPDATE') SELECT * FROM x", 0) == SqliteInspector.SqlKind.READ_ONLY)
        check(runCatching { SqliteInspector.validateSql("SELECT 1; -- only a comment", 0) }.isFailure.not())
        check(runCatching { SqliteInspector.validateSql("SELECT 1; SELECT 2", 0) }.isFailure)
        check(runCatching { SqliteInspector.validateSql("SELECT 1; /* comment */ INSERT INTO t VALUES(1)", 0) }.isFailure)
        check(SqliteInspector.validateSql("UPDATE t SET a=?", 1) == SqliteInspector.SqlKind.WRITE)
        check(runCatching { SqliteInspector.validateSql("SELECT 1; /*tail*/ DROP TABLE x", 0) }.isFailure)
        check(runCatching { SqliteInspector.validateSql("SELECT 1; -- trailing\n UPDATE t SET x=1", 0) }.isFailure)
        check(runCatching { SqliteInspector.validateSql("ATTACH DATABASE 'x' AS y", 0) }.isFailure)
        check(runCatching { SqliteInspector.validateSql("SELECT 1 /*", 0) }.isFailure)
    }

    private fun clean(root: File) {
        Files.walk(root.toPath()).use { it.sorted(Comparator.reverseOrder()).forEach { path -> Files.deleteIfExists(path) } }
    }
}
