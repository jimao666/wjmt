package com.suibian.sunfile.data

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID

/** Bounded same-volume journal for a confirmed multi-file text replace. */
object FileTransactions {
    data class Edit(val path: File, val expectedSha256: String, val replacement: ByteArray)
    data class Result(val written: Int, val complete: Boolean, val rolledBack: Boolean, val errors: List<String>)
    private data class Prepared(val edit: Edit, val original: ByteArray, val temp: File, val time: Long, val beforeSha: String)
    private const val MAX_FILES = 512
    private const val MAX_TOTAL = 16L * 1024 * 1024
    private const val MAX_FILE = 2 * 1024 * 1024

    fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }

    /** All sources are verified before any destination changes; no overwrite aliases, links or escapes. */
    fun commit(edits: List<Edit>, checkpoint: () -> Unit = {}): Result {
        require(edits.isNotEmpty() && edits.size <= MAX_FILES) { "文件数量超出安全上限" }
        require(edits.map { it.path.absoluteFile.normalize() }.distinct().size == edits.size) { "包含重复目标" }
        val prepared = ArrayList<Prepared>(edits.size)
        val committed = ArrayList<Prepared>()
        var rollbackComplete = true
        var total = 0L
        try {
            for (edit in edits) {
                checkpoint()
                val path = edit.path.absoluteFile.normalize()
                require(path.canonicalFile == path && Files.isRegularFile(path.toPath(), NOFOLLOW_LINKS)) { "目标不存在、不是普通文件或含链接：$path" }
                val parent = path.parentFile ?: error("无父目录")
                require(parent.canonicalFile == parent) { "父目录含符号链接：$parent" }
                val before = path.readBytes()
                require(before.size <= MAX_FILE && edit.replacement.size <= MAX_FILE) { "单文件超过 2 MiB" }
                total += before.size.toLong() + edit.replacement.size
                require(total <= MAX_TOTAL) { "事务数据超过 16 MiB" }
                require(sha256(before) == edit.expectedSha256) { "文件已变化，请重新预览：$path" }
                val temp = File.createTempFile(".replace-${UUID.randomUUID()}-", ".tmp", parent)
                try {
                    FileOutputStream(temp).use { out -> out.write(edit.replacement); out.fd.sync() }
                    if (before.isNotEmpty()) runCatching {
                        Files.setPosixFilePermissions(temp.toPath(), Files.getPosixFilePermissions(path.toPath(), NOFOLLOW_LINKS))
                    }
                    prepared += Prepared(edit, before, temp, path.lastModified(), sha256(before))
                } catch (e: Exception) { temp.delete(); throw e }
            }
            val commitPlan = prepared.toList()
            for (p in commitPlan) {
                checkpoint()
                val path = p.edit.path.absoluteFile.normalize()
                require(path.canonicalFile == path && Files.isRegularFile(path.toPath(), NOFOLLOW_LINKS)) { "提交期间目标路径改变：$path" }
                require(sha256(path.readBytes()) == p.edit.expectedSha256) { "确认后文件又发生变化：$path" }
                // Atomic rename on one filesystem. A missing atomic-rename guarantee fails closed.
                Files.move(p.temp.toPath(), path.toPath(), StandardCopyOption.ATOMIC_MOVE)
                committed += p
            }
            return Result(committed.size, complete = true, rolledBack = false, errors = emptyList())
        } catch (failure: Exception) {
            val wasCancelled = failure is java.util.concurrent.CancellationException
            val rollbackErrors = ArrayList<String>()
            for (p in committed.asReversed()) {
                val path = p.edit.path
                try {
                    require(path.canonicalFile == path && Files.isRegularFile(path.toPath(), NOFOLLOW_LINKS)) { "回滚目标已变化" }
                    require(sha256(path.readBytes()) == sha256(p.edit.replacement)) { "并发修改，拒绝覆盖" }
                    val restore = File.createTempFile(".rollback-", ".tmp", path.parentFile)
                    FileOutputStream(restore).use { out -> out.write(p.original); out.fd.sync() }
                    Files.setLastModifiedTime(restore.toPath(), java.nio.file.attribute.FileTime.fromMillis(p.time))
                    Files.move(restore.toPath(), path.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                    runCatching { FileOutputStream(path.parentFile, true).use { it.fd.sync() } }
                } catch (e: Exception) { rollbackComplete = false; rollbackErrors += "$path：${e.message}" }
            }
            prepared.forEach { runCatching { Files.deleteIfExists(it.temp.toPath()) } }
            rollbackErrors.add(0, "事务停止：${failure.message ?: failure.javaClass.simpleName}")
            if (wasCancelled) Thread.currentThread().interrupt()
            return if (rollbackComplete) {
                prepared.forEach { runCatching { Files.deleteIfExists(it.temp.toPath()) } }
                Result(0, complete = false, rolledBack = true, errors = rollbackErrors)
            } else Result(committed.size, complete = false, rolledBack = false, errors = rollbackErrors)
        } finally {
            prepared.forEach { runCatching { Files.deleteIfExists(it.temp.toPath()) } }
        }
    }

    data class RecoveryPreview(val journal: File, val entries: Int, val targets: List<String>, val fingerprint: String? = null)
    private data class JournalItem(val target: File, val backup: File, val before: String, val after: String)

    /** Preview only incomplete intents; normal commits remove the intent after all targets publish. */
    fun pendingRecovery(journalDir: File): RecoveryPreview? {
        if (!journalDir.isDirectory) return null
        val journal = journalDir.listFiles()?.filter { it.isFile && it.extension == "txn" }?.sortedByDescending { it.lastModified() }?.firstOrNull() ?: return null
        val items = parseJournal(journalDir, journal) ?: return RecoveryPreview(journal, 0, listOf("日志损坏：${journal.name}"))
        return RecoveryPreview(journal, items.size, items.map { it.target.absolutePath }, journalFingerprint(journal))
    }

    /** User-confirmed recovery of the last unfinished transaction; refuse to overwrite unrelated edits. */
    fun recoverPending(journalDir: File): Result? {
        val preview = pendingRecovery(journalDir) ?: return null
        return recoverReviewed(journalDir, preview) { true }
    }

    internal fun recoverReviewed(journalDir: File, preview: RecoveryPreview, allowed: (File) -> Boolean): Result {
        fun refuse(reason: String) = Result(0, false, false, listOf(reason))
        if (preview.fingerprint == null || pendingRecovery(journalDir) != preview) return refuse("恢复日志已变化或无效，请重新预览")
        val items = parseJournal(journalDir, preview.journal) ?: return refuse("恢复日志损坏，保留现场")
        if (journalFingerprint(preview.journal) != preview.fingerprint || items.map { it.target.absolutePath } != preview.targets ||
            items.any { !allowed(it.target) })
            return refuse("恢复日志已变化或目标不在允许的目录内")
        val backups = try {
            var total = 0L
            items.associateWith { item ->
                val bytes = recoveryBytes(item.backup)
                total += bytes.size
                require(total <= MAX_TOTAL && sha256(bytes) == item.before) { "备份摘要不匹配或超过事务上限" }
                bytes
            }
        } catch (e: Exception) { return refuse("备份无法验证：${e.message}") }
        val conflicts = ArrayList<String>()
        val restore = ArrayList<JournalItem>()
        // Validate the entire recovery plan before touching any target, preventing half-rollback on a later race.
        for (item in items) {
            val current = runCatching { sha256(recoveryBytes(item.target)) }.getOrNull()
            when (current) {
                item.after -> restore += item
                item.before -> Unit
                else -> conflicts += "拒绝覆盖用户改动：${item.target}"
            }
        }
        if (restore.isEmpty()) {
            if (conflicts.isNotEmpty()) return Result(0, false, false, conflicts)
            // No-op intent (all targets still contain original bytes): discard unused backups.
            items.forEach { Files.deleteIfExists(it.backup.toPath()) }
            Files.deleteIfExists(preview.journal.toPath())
            return Result(0, false, true, emptyList())
        }
        var restored = 0
        try {
            for (item in restore.asReversed()) {
                require(item.target.canonicalFile == item.target && item.target.isFile && sha256(recoveryBytes(item.target)) == item.after) { "恢复目标在检查后变化，拒绝覆盖" }
                val temp = File.createTempFile(".txn-restore-", ".tmp", item.target.parentFile)
                try {
                    FileOutputStream(temp).use { output -> output.write(backups.getValue(item)); output.fd.sync() }
                    Files.move(temp.toPath(), item.target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                    runCatching { FileOutputStream(item.target.parentFile, true).use { it.fd.sync() } }
                    restored++
                } finally { Files.deleteIfExists(temp.toPath()) }
            }
            if (conflicts.isEmpty()) {
                items.forEach { Files.deleteIfExists(it.backup.toPath()) }
                Files.deleteIfExists(preview.journal.toPath())
                return Result(restored, false, true, emptyList())
            }
            return Result(restored, false, false, conflicts)
        } catch (error: Exception) {
            return Result(restored, false, false, listOf("恢复未完成，保留恢复日志：${error.message}"))
        }
    }

    private fun recoveryBytes(file: File, limit: Int = MAX_FILE): ByteArray {
        require(file.canonicalFile == file.absoluteFile.normalize() && Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS)) { "恢复文件路径无效" }
        val size = Files.size(file.toPath())
        require(size in 0..limit.toLong()) { "恢复文件超过大小上限" }
        return ByteArray(size.toInt()).also { bytes ->
            java.io.DataInputStream(Files.newInputStream(file.toPath(), NOFOLLOW_LINKS)).use {
                it.readFully(bytes)
                require(it.read() == -1) { "读取期间文件大小变化" }
            }
        }
    }

    private fun journalFingerprint(journal: File): String? = runCatching { sha256(recoveryBytes(journal, 1024 * 1024)) }.getOrNull()

    private fun parseJournal(directory: File, journal: File): List<JournalItem>? = runCatching {
        val lines = recoveryBytes(journal, 1024 * 1024).toString(Charsets.UTF_8).reader().readLines()
        require(lines.firstOrNull() == "TXN2" && (lines.size - 1) % 4 == 0 && (lines.size - 1) / 4 in 1..MAX_FILES)
        lines.drop(1).chunked(4).map { row ->
            val target = File(row[0].decodeHex()).absoluteFile.normalize()
            val name = row[1].decodeHex()
            require(name.endsWith(".undo") && File(name).name == name)
            val backup = File(directory, name).absoluteFile.normalize()
            require(target.canonicalFile == target && target.isFile && backup.parentFile?.canonicalFile == directory.canonicalFile && backup.isFile)
            require(row[2].matches(Regex("[0-9a-f]{64}")) && row[3].matches(Regex("[0-9a-f]{64}")))
            JournalItem(target, backup, row[2], row[3])
        }
    }.getOrNull()

    /** Persists bounded inverse data before publishing replacements; removes intent only after commit. */
    fun commitWithJournal(edits: List<Edit>, journalDir: File, checkpoint: () -> Unit = {}): Result {
        require(edits.isNotEmpty() && edits.size <= MAX_FILES)
        require(edits.map { it.path.absoluteFile.normalize() }.distinct().size == edits.size) { "包含重复目标" }
        var transaction: File? = null
        val snapshots = ArrayList<Triple<File, File, String>>()
        var journalBytes = 0L
        return try {
            require(journalDir.isDirectory || journalDir.mkdirs())
            require(journalDir.canonicalFile == journalDir.absoluteFile.normalize()) { "恢复日志目录包含链接" }
            edits.forEach { edit ->
                checkpoint()
                val target = edit.path.absoluteFile.normalize()
                require(target.canonicalFile == target && Files.isRegularFile(target.toPath(), NOFOLLOW_LINKS)) { "目标不是本地普通文件：$target" }
                require(target.parentFile?.canonicalFile == target.parentFile?.absoluteFile?.normalize()) { "目标父目录含链接" }
                val before = target.readBytes()
                require(before.size <= MAX_FILE && edit.replacement.size <= MAX_FILE) { "单文件超过 2 MiB" }
                journalBytes += before.size.toLong() + edit.replacement.size
                require(journalBytes <= MAX_TOTAL) { "事务数据超过 16 MiB" }
                require(sha256(before) == edit.expectedSha256) { "文件已变化：$target" }
                val backup = File.createTempFile(".txn-", ".undo", journalDir)
                FileOutputStream(backup).use { it.write(before); it.fd.sync() }
                snapshots += Triple(target, backup, sha256(edit.replacement))
            }
            val id = UUID.randomUUID().toString()
            transaction = File(journalDir, "$id.txn")
            val transactionItems = edits.zip(snapshots).map { (edit, snapshot) ->
                val target = snapshot.first
                require(target.canonicalFile == target && Files.isRegularFile(target.toPath(), NOFOLLOW_LINKS))
                require(sha256(target.readBytes()) == edit.expectedSha256) { "保存日志期间文件变化：$target" }
                JournalItem(target, snapshot.second, snapshot.second.readBytes().let(::sha256), snapshot.third)
            }
            // Persist intent + complete inverse data before touching any destination.
            val temp = File.createTempFile(".txn-record-", ".tmp", journalDir)
            try {
                FileOutputStream(temp).use { stream ->
                    stream.write("TXN2\n".toByteArray())
                    transactionItems.forEach { item ->
                        stream.write((item.target.absolutePath.encodeHex() + "\n" + item.backup.name.encodeHex() + "\n" + item.before + "\n" + item.after + "\n").toByteArray())
                    }
                    stream.fd.sync()
                }
                Files.move(temp.toPath(), transaction.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } finally { Files.deleteIfExists(temp.toPath()) }

            val committed = ArrayList<Edit>()
            try {
                for (edit in edits) {
                    checkpoint()
                    val target = edit.path.absoluteFile.normalize()
                    require(target.canonicalFile == target && Files.isRegularFile(target.toPath(), NOFOLLOW_LINKS) && sha256(target.readBytes()) == edit.expectedSha256) {
                        "确认后文件改变，已停止：$target"
                    }
                    val staged = File.createTempFile(".txn-stage-", ".tmp", target.parentFile)
                    try {
                        FileOutputStream(staged).use { it.write(edit.replacement); it.fd.sync() }
                        Files.move(staged.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                        runCatching { FileOutputStream(target.parentFile, true).use { it.fd.sync() } }
                        committed += edit
                        checkpoint() // fault-injection and cancellation point after durable publication; journal can roll back
                    } finally { Files.deleteIfExists(staged.toPath()) }
                }
                // All targets are durable before deleting the recovery intent.
                Files.deleteIfExists(checkNotNull(transaction).toPath())
                transactionItems.forEach { Files.deleteIfExists(it.backup.toPath()) }
                Result(committed.size, complete = true, rolledBack = false, errors = emptyList())
            } catch (failure: Exception) {
                val recovery = recoverPending(journalDir)
                if (recovery?.rolledBack == true) {
                    Result(0, complete = false, rolledBack = true, errors = listOf("事务停止并已自动恢复：${failure.message}"))
                } else {
                    Result(committed.size, complete = false, rolledBack = false,
                        errors = listOf("事务停止，自动恢复受阻：${failure.message}") + (recovery?.errors ?: emptyList()))
                }
            }
        } catch (error: Exception) {
            // Once intent is published, retain all backups and journal for explicit next-start recovery.
            if (transaction == null) snapshots.forEach { (_, backup, _) -> runCatching { backup.delete() } }
            Result(0, false, false, listOf(error.message ?: error.javaClass.simpleName))
        }
    }

    private fun String.encodeHex(): String = toByteArray(Charsets.UTF_8).joinToString("") { "%02x".format(it.toInt() and 255) }
    private fun String.decodeHex(): String {
        require(length % 2 == 0 && length <= 8192)
        val bytes = ByteArray(length / 2) { index -> substring(index * 2, index * 2 + 2).toInt(16).toByte() }
        return bytes.toString(Charsets.UTF_8)
    }
}
