package com.suibian.sunfile.data

import java.io.File
import java.io.InputStreamReader
import java.nio.file.Files
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipFile

/** Downloadable offline phrase packs. The runtime remains local; imported packs are not machine-translation models. */
object OfflineLanguagePacks {
    data class RemotePack(val id: String, val from: String, val to: String, val name: String, val url: String, val sha256: String)
    data class PackInfo(val id: String, val from: String, val to: String, val name: String, val phrases: Int, val file: File)
    private const val MAX_INDEX = 256 * 1024
    private const val MAX_PACK = 32 * 1024 * 1024
    private const val MAX_ENTRIES = 100_000
    private val idPattern = Regex("[a-z0-9][a-z0-9_-]{0,63}")
    private val langPattern = Regex("[a-z]{2,3}(?:-[A-Z]{2})?")
    private val shaPattern = Regex("[0-9a-f]{64}")

    fun parseIndex(bytes: ByteArray): List<RemotePack> {
        require(bytes.size <= MAX_INDEX) { "语言包索引超过 256 KiB" }
        val text = Charsets.UTF_8.newDecoder()
            .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
            .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
            .decode(java.nio.ByteBuffer.wrap(bytes)).toString()
        val result = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith('#') }.map { line ->
            val fields = line.split('|')
            require(fields.size == 6) { "语言包索引行格式错误" }
            val id = fields[0]
            val from = fields[1]
            val to = fields[2]
            val name = fields[3]
            val rawUrl = fields[4]
            val sha = fields[5]
            require(idPattern.matches(id) && langPattern.matches(from) && langPattern.matches(to) && name.length in 1..100 && shaPattern.matches(sha))
            val uri = URL(rawUrl)
            require(uri.protocol == "https" && uri.userInfo == null && uri.host.isNotBlank() && uri.ref == null) { "语言包仅允许 HTTPS 下载" }
            require(rawUrl.length <= 2048 && name.none { it.code < 0x20 || it == '|' }) { "语言包名称或下载地址无效" }
            RemotePack(id, from, to, name, rawUrl, sha)
        }.toList()
        require(result.size <= 200 && result.map { it.id }.distinct().size == result.size) { "语言包过多或 ID 重复" }
        return result
    }

    fun download(pack: RemotePack, directory: File, connectTimeoutMs: Int = 12_000): PackInfo {
        val checked = parseIndex("${pack.id}|${pack.from}|${pack.to}|${pack.name}|${pack.url}|${pack.sha256}".toByteArray(Charsets.UTF_8)).single()
        require(checked == pack) { "语言包索引信息无效" }
        require(connectTimeoutMs in 1_000..60_000) { "网络超时配置无效" }
        require(directory.isDirectory || directory.mkdirs())
        require(directory.canonicalFile == directory.absoluteFile.normalize()) { "语言包目录不能含链接" }
        val connection = URL(pack.url).openConnection() as? HttpURLConnection ?: error("不支持的下载协议")
        connection.connectTimeout = connectTimeoutMs
        connection.readTimeout = connectTimeoutMs
        connection.instanceFollowRedirects = false
        connection.setRequestProperty("Accept", "application/zip, application/octet-stream")
        val temporary = File.createTempFile(".langpack-", ".download", directory)
        try {
            connection.connect()
            require(connection.responseCode == HttpURLConnection.HTTP_OK) { "下载失败 HTTP ${connection.responseCode}；重定向不会自动跟随" }
            val advertised = connection.contentLengthLong
            require(advertised in -1..MAX_PACK.toLong()) { "语言包超过 32 MiB" }
            var total = 0L
            connection.inputStream.use { input -> temporary.outputStream().use { output ->
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    total += n
                    require(total <= MAX_PACK) { "语言包超过 32 MiB" }
                    output.write(buffer, 0, n)
                }
                output.fd.sync()
            } }
            if (advertised >= 0) require(total == advertised) { "下载大小与 Content-Length 不匹配" }
            val digest = MessageDigest.getInstance("SHA-256")
            temporary.inputStream().use { input -> val buffer = ByteArray(16 * 1024); while (true) { val n = input.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) } }
            val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
            require(actual == pack.sha256) { "语言包 SHA-256 校验失败" }
            val info = validateArchive(temporary, pack)
            val target = File(directory, "${pack.id}.zip").absoluteFile.normalize()
            require(target.parentFile?.canonicalFile == directory.canonicalFile && target.canonicalFile == target && !target.exists()) { "该语言包已存在或目标路径无效" }
            // CREATE_NEW reserves final name without replacing a concurrently installed package.
            var createdByUs = false
            try {
                val bytes = temporary.readBytes()
                Files.newOutputStream(target.toPath(), java.nio.file.StandardOpenOption.CREATE_NEW, java.nio.file.StandardOpenOption.WRITE).use { output ->
                    createdByUs = true
                    output.write(bytes)
                    output.flush()
                }
                require(hash(bytes) == actual) { "安装后语言包哈希改变" }
                return info.copy(file = target)
            } catch (error: Exception) {
                if (createdByUs) runCatching { Files.deleteIfExists(target.toPath()) }
                throw error
            }
        } finally { connection.disconnect(); Files.deleteIfExists(temporary.toPath()) }
    }

    fun importArchive(source: File, directory: File): PackInfo {
        require(directory.isDirectory || directory.mkdirs())
        val base = directory.canonicalFile
        require(base == directory.absoluteFile.normalize()) { "目标目录包含链接" }
        require(source.isFile && !Files.isSymbolicLink(source.toPath()) && source.length() in 1..MAX_PACK.toLong()) { "语言包文件无效或超过32 MiB" }
        val temporary = File.createTempFile(".langpack-import-", ".tmp", directory)
        try {
            source.inputStream().use { input -> temporary.outputStream().use { output -> input.copyTo(output); output.fd.sync() } }
            val info = validateArchive(temporary, null)
            val target = File(directory, "${info.id}.zip").absoluteFile.normalize()
            require(target.parentFile?.canonicalFile == base && target.canonicalFile == target && !target.exists()) { "语言包已安装或目标无效" }
            var createdByUs = false
            try {
                val bytes = temporary.readBytes()
                Files.newOutputStream(target.toPath(), java.nio.file.StandardOpenOption.CREATE_NEW, java.nio.file.StandardOpenOption.WRITE).use { output ->
                    createdByUs = true
                    output.write(bytes); output.flush()
                }
                return info.copy(file = target)
            } catch (error: Exception) {
                if (createdByUs) runCatching { Files.deleteIfExists(target.toPath()) }
                throw error
            }
        } finally { Files.deleteIfExists(temporary.toPath()) }
    }

    fun installed(directory: File): List<PackInfo> = directory.listFiles()?.filter { it.isFile && it.extension == "zip" && !Files.isSymbolicLink(it.toPath()) }
        ?.mapNotNull { file -> runCatching { validateArchive(file, null).copy(file = file) }.getOrNull() }?.sortedBy { it.name } ?: emptyList()

    fun remove(directory: File, packId: String): Boolean {
        require(idPattern.matches(packId)) { "语言包 ID 无效" }
        val base = directory.canonicalFile
        val target = File(directory, "$packId.zip").absoluteFile.normalize()
        require(target.parentFile?.canonicalFile == base && target.canonicalFile == target) { "语言包路径不安全" }
        if (!target.exists()) return false
        require(!java.nio.file.Files.isSymbolicLink(target.toPath()) && target.isFile) { "拒绝删除非普通文件" }
        return java.nio.file.Files.deleteIfExists(target.toPath())
    }

    data class Translation(val text: String, val replacements: Int, val matchedCharacters: Int, val totalCharacters: Int)
    private data class Rule(val source: String, val target: String, val ignoreCase: Boolean, val wordBoundary: Boolean)
    const val MAX_INPUT = 16_384
    private const val MAX_PHRASE = 512
    private const val MAX_TRANSLATION = 2048

    /** Greedy local literal matching; unknown spans are preserved. No regex, scripting or network fallback. */
    fun translate(packFile: File, input: String): Translation {
        require(input.length <= MAX_INPUT) { "文本超过 $MAX_INPUT 字符" }
        if (input.isEmpty()) return Translation(input, 0, 0, 0)
        val rules = loadRules(packFile).sortedWith(compareByDescending<Rule> { it.source.length }.thenBy { it.source })
        // Index by first folded character so each input offset examines only plausible literal prefixes,
        // not every installed rule (large phrase packs must remain responsive on-device).
        val byFirstChar = rules.groupBy { it.source.first().lowercaseChar() }
        val output = StringBuilder(input.length)
        var offset = 0
        var replacements = 0
        var matched = 0
        while (offset < input.length) {
            val candidates = byFirstChar[input[offset].lowercaseChar()].orEmpty()
            val rule = candidates.firstOrNull { candidate ->
                val end = offset + candidate.source.length
                if (end > input.length || !input.regionMatches(offset, candidate.source, 0, candidate.source.length, candidate.ignoreCase)) false
                else if (!candidate.wordBoundary) true
                else {
                    val leftWord = candidate.source.firstOrNull()?.isWordChar() == true
                    val rightWord = candidate.source.lastOrNull()?.isWordChar() == true
                    (!leftWord || offset == 0 || !input[offset - 1].isWordChar()) &&
                        (!rightWord || end == input.length || !input[end].isWordChar())
                }
            }
            if (rule == null) output.append(input[offset++])
            else { output.append(rule.target); offset += rule.source.length; matched += rule.source.length; replacements++ }
        }
        return Translation(output.toString(), replacements, matched, input.length)
    }

    private fun Char.isWordChar(): Boolean = isLetterOrDigit() || this == '_'

    fun entries(packFile: File): Map<String, String> = loadRules(packFile).associate { it.source to it.target }

    /** phrases.tsv: source<TAB>target. rules.tsv: source<TAB>target<TAB>ignoreCase(0|1)<TAB>wordBoundary(0|1). */
    private fun loadRules(packFile: File): List<Rule> {
        val result = ArrayList<Rule>()
        require(packFile.isFile && !Files.isSymbolicLink(packFile.toPath()) && packFile.length() in 1..MAX_PACK.toLong()) { "语言包文件无效" }
        ZipFile(packFile).use { zip ->
            fun read(path: String, flags: Boolean) {
                val entry = zip.getEntry(path) ?: return
                require(!entry.isDirectory && entry.size in 0..MAX_PACK.toLong()) { "语言包内容超限：$path" }
                var consumed = 0L
                InputStreamReader(zip.getInputStream(entry), Charsets.UTF_8.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT).onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)).buffered().useLines { lines ->
                    lines.forEach { raw ->
                        consumed += raw.length.toLong() * 4 + 4
                        require(consumed <= MAX_PACK) { "规则解压数据超过 32 MiB" }
                        val line = raw.removeSuffix("\r")
                        if (line.isBlank() || line.startsWith('#')) return@forEach
                        require(result.size < MAX_ENTRIES) { "翻译规则超过 $MAX_ENTRIES" }
                        val parts = line.split('\t')
                        require(parts.size == if (flags) 4 else 2) { "规则行格式错误：$path" }
                        val source = parts[0]; val target = parts[1]
                        require(source.isNotBlank() && source.length <= MAX_PHRASE && target.length <= MAX_TRANSLATION) { "短语长度超限" }
                        val ignoreCase = if (!flags) true else when (parts[2]) { "0" -> false; "1" -> true; else -> error("ignoreCase 仅支持0/1") }
                        val boundary = if (!flags) true else when (parts[3]) { "0" -> false; "1" -> true; else -> error("wordBoundary 仅支持0/1") }
                        require(result.none { it.source.equals(source, ignoreCase = ignoreCase) && it.ignoreCase == ignoreCase && it.wordBoundary == boundary }) { "重复规则：$source" }
                        result += Rule(source, target, ignoreCase, boundary)
                    }
                }
            }
            read("phrases.tsv", false)
            read("rules.tsv", true)
        }
        return result
    }

    private fun validateArchive(file: File, remote: RemotePack?): PackInfo {
        require(file.length() in 1..MAX_PACK.toLong())
        require(file.isFile && !Files.isSymbolicLink(file.toPath())) { "拒绝链接或非普通语言包文件" }
        ZipFile(file).use { zip ->
            val manifest = zip.getEntry("manifest.txt") ?: error("语言包缺少 manifest.txt")
            require(!manifest.isDirectory && manifest.size in 1..4096)
            val manifestLines = InputStreamReader(zip.getInputStream(manifest), Charsets.UTF_8.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT).onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)).buffered().useLines { lines -> lines.map { it.trim() }.filter { it.isNotEmpty() }.toList() }
            require(manifestLines.size <= 16 && manifestLines.all { line -> line.length <= 512 && line.none { ch -> ch.code < 0x20 } }) { "manifest 内容超限或含控制字符" }
            val fields = manifestLines.associate { line -> val p = line.indexOf('='); require(p > 0); line.substring(0, p) to line.substring(p + 1) }
            require(fields.size == manifestLines.size && fields.keys.all { it in setOf("schema", "id", "from", "to", "name") }) { "manifest 键重复或包含未知字段" }
            val id = fields.getValue("id")
            val from = fields.getValue("from")
            val to = fields.getValue("to")
            val name = fields.getValue("name")
            require((fields["schema"] ?: "1") == "1") { "不支持语言包 schema version" }
            require(zip.getEntry("phrases.tsv") != null || zip.getEntry("rules.tsv") != null) { "语言包没有翻译规则文件" }
            require(idPattern.matches(id) && langPattern.matches(from) && langPattern.matches(to) && name.length in 1..100 && name.none { it.code < 0x20 })
            val files = zip.entries().asSequence().filter { !it.isDirectory }.toList()
            require(files.size <= 8 && files.all { it.name in setOf("manifest.txt", "phrases.tsv", "rules.tsv", "README.txt", "LICENSE.txt") }) { "语言包包含未知或过多文件" }
            if (remote != null) require(remote.id == id && remote.from == from && remote.to == to && remote.name == name) { "语言包元数据与索引不匹配" }
            for (path in listOf("phrases.tsv", "rules.tsv")) zip.getEntry(path)?.let { entry ->
                require(!entry.isDirectory && entry.size in 0..MAX_PACK.toLong()) { "规则文件无效：$path" }
            }
            return PackInfo(id, from, to, name, entries(file).size, file)
        }
    }

    private fun hash(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }

    fun normalizeLanguageTag(tag: String): String = tag.trim().replace('_', '-').lowercase(Locale.ROOT)
}
