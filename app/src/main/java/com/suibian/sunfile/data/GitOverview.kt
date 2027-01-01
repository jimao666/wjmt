package com.suibian.sunfile.data

import java.io.File
import java.nio.file.Files

/** 只读 Git 元数据，不运行命令、不读取配置、不触网。不是工作区 status。 */
object GitOverview {
    data class Branch(val name: String, val objectId: String)
    data class WorktreeEntry(val path: String, val indexMode: String?, val indexObject: String?, val stage: Int?, val worktree: String,
        val staged: String = "未解析")
    data class Worktree(val entries: List<WorktreeEntry>, val complete: Boolean, val scannedFiles: Int)
    data class Commit(val objectId: String, val treeId: String, val parents: List<String>, val author: String, val subject: String, val time: Long)
    data class TreeEntry(val path: String, val mode: String, val objectId: String, val kind: String)
    data class Overview(val root: File, val metadata: File, val head: String, val branches: List<Branch>, val warnings: List<String>, val worktree: Worktree,
        val commits: List<Commit>, val headTree: List<TreeEntry>)
    private val oid = Regex("[0-9a-fA-F]{40}|[0-9a-fA-F]{64}")
    private fun text(file: File, limit: Int = 4096): String {
        require(file.isFile && file.length() <= limit) { "元数据不存在或超过 $limit 字节：${file.name}" }
        return file.inputStream().use {
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val count = it.read(buffer)
                if (count < 0) break
                require(output.size() + count <= limit) { "元数据超过读取上限" }
                output.write(buffer, 0, count)
            }
            output.toByteArray().toString(Charsets.UTF_8)
        }
    }
    private fun refPath(value: String): Boolean = value.startsWith("refs/") &&
        value.split('/').all { it.isNotEmpty() && it != "." && it != ".." && '\\' !in it } &&
        value.none { it.isWhitespace() || it.code < 32 || it == '\u007f' }

    private data class IndexEntry(val mode: String, val objectId: String, val stage: Int, val path: String, val skipWorktree: Boolean = false, val assumeUnchanged: Boolean = false)
    private data class IndexConfig(val oidBytes: Int, val hashName: String, val filter: String?)

    private fun indexConfig(metadata: File): IndexConfig {
        val configFile = File(metadata, "config")
        val config = if (configFile.isFile && configFile.length() <= 1024 * 1024) text(configFile, 1024 * 1024) else ""
        val sha256 = Regex("(?im)^\\s*objectformat\\s*=\\s*sha256\\s*$").containsMatchIn(config)
        val filter = Regex("(?im)^\\s*filter\\s*=\\s*(.+?)\\s*$").find(config)?.groupValues?.get(1)
        return IndexConfig(if (sha256) 32 else 20, if (sha256) "SHA-256" else "SHA-1", filter)
    }

    private data class GitObject(val type: String, val body: ByteArray)

    private data class PackLocation(val pack: File, val offset: Long, val nextOffset: Long? = null)
    private data class PackStat(val size: Long, val modified: Long)
    private data class PackOffsets(val stat: PackStat, val offsets: LongArray)
    private val packCacheLock = Any()
    private val packIndexLists = LinkedHashMap<String, List<File>>()
    private val validatedPacks = LinkedHashMap<String, PackStat>()
    private val packOffsetsCache = LinkedHashMap<String, PackOffsets>()
    private val validatedIndexes = LinkedHashMap<String, PackStat>()
    private val maxPackIndexBytes = 32L * 1024 * 1024
    private val maxPackObjectIds = 500_000
    private val maxValidatedFiles = 128
    private val maxCachedRepositories = 32

    private fun digestPrefix(file: File, length: Long, algorithm: String): ByteArray {
        require(length >= 0 && length <= file.length())
        val digest = java.security.MessageDigest.getInstance(algorithm)
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            var remaining = length
            while (remaining > 0) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException("Git pack checksum canceled")
                val wanted = minOf(buffer.size.toLong(), remaining).toInt()
                val n = input.read(buffer, 0, wanted)
                require(n > 0) { "Git file truncated during checksum" }
                digest.update(buffer, 0, n)
                remaining -= n
            }
        }
        return digest.digest()
    }

    private fun offsetsForPack(pack: File, index: File, config: IndexConfig, count: Int, offsetsStart: Long, largeStart: Long): LongArray {
        val key = "${pack.canonicalPath}:${config.hashName}"
        val stat = PackStat(pack.length(), pack.lastModified())
        synchronized(packCacheLock) { packOffsetsCache[key]?.takeIf { it.stat == stat }?.let { return it.offsets } }
        require(count <= maxPackObjectIds && offsetsStart + count.toLong() * 4L <= index.length())
        val offsets = LongArray(count)
        java.io.RandomAccessFile(index, "r").use { raf ->
            for (i in 0 until count) {
                raf.seek(offsetsStart + i.toLong() * 4)
                val b = ByteArray(4); raf.readFully(b); val raw = readUInt(b, 0)
                offsets[i] = if ((raw and 0x80000000L) != 0L) {
                    val slot = raw and 0x7fffffffL
                    val pos = largeStart + slot * 8L
                    require(slot < maxPackObjectIds && pos + 8 <= raf.length()) { "Git pack offset table invalid" }
                    raf.seek(pos); val large = ByteArray(8); raf.readFully(large); readULong(large, 0)
                } else raw
            }
        }
        require(offsets.all { it >= 12L } && offsets.distinct().size == offsets.size) { "Git pack offsets invalid or duplicated" }
        val sorted = offsets.sortedArray()
        synchronized(packCacheLock) {
            packOffsetsCache[key] = PackOffsets(stat, sorted)
            while (packOffsetsCache.size > maxValidatedFiles) packOffsetsCache.remove(packOffsetsCache.keys.first())
        }
        return sorted
    }

    private fun remember(cache: LinkedHashMap<String, PackStat>, key: String, stat: PackStat) = synchronized(packCacheLock) {
        cache[key] = stat
        while (cache.size > maxValidatedFiles) cache.remove(cache.keys.first())
    }
    private fun cached(cache: LinkedHashMap<String, PackStat>, key: String): PackStat? = synchronized(packCacheLock) { cache[key] }
    private fun rememberIndexList(key: String, files: List<File>) = synchronized(packCacheLock) {
        packIndexLists[key] = files
        while (packIndexLists.size > maxCachedRepositories) packIndexLists.remove(packIndexLists.keys.first())
    }

    private fun indexForObjectId(index: File, objectId: String, config: IndexConfig): PackLocation? {
        if (!index.isFile || index.length() > maxPackIndexBytes || objectId.length != config.oidBytes * 2) return null
        val packFile = File(index.parentFile, index.name.removeSuffix(".idx") + ".pack")
        val stat = PackStat(index.length(), index.lastModified())
        val indexKey = "${index.canonicalPath}:${config.hashName}"
        java.io.RandomAccessFile(index, "r").use { raf ->
            require(raf.length() >= 8 + 256L * 4 + config.oidBytes * 2L) { "Git pack index truncated" }
            val signature = ByteArray(8); raf.readFully(signature)
            if (!signature.copyOfRange(0, 4).contentEquals(byteArrayOf(-1, 0x74, 0x4f, 0x63)) || readUInt(signature, 4) != 2L) return null
            if (cached(validatedIndexes, indexKey) != stat) {
                val actual = digestPrefix(index, raf.length() - config.oidBytes, config.hashName)
                raf.seek(raf.length() - config.oidBytes)
                val expected = ByteArray(config.oidBytes); raf.readFully(expected)
                require(java.security.MessageDigest.isEqual(actual, expected)) { "Git pack index checksum mismatch" }
                remember(validatedIndexes, indexKey, stat)
            }
            raf.seek(8 + 255L * 4)
            val countBytes = ByteArray(4); raf.readFully(countBytes)
            val nLong = readUInt(countBytes, 0)
            require(nLong in 0..maxPackObjectIds.toLong()) { "Git pack index object count exceeds limit" }
            val n = nLong.toInt()
            val namesStart = 8L + 256L * 4
            val crcStart = namesStart + n.toLong() * config.oidBytes
            val offsetsStart = crcStart + n.toLong() * 4
            val largeStart = offsetsStart + n.toLong() * 4
            require(largeStart + config.oidBytes * 2L <= raf.length()) { "Git pack index tables truncated" }
            val wanted = ByteArray(config.oidBytes) { i -> objectId.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
            var low = 0; var high = n - 1; var found = -1
            val candidate = ByteArray(config.oidBytes)
            while (low <= high) {
                val mid = (low + high) ushr 1
                raf.seek(namesStart + mid.toLong() * config.oidBytes)
                raf.readFully(candidate)
                var cmp = 0
                for (j in wanted.indices) { cmp = (candidate[j].toInt() and 255).compareTo(wanted[j].toInt() and 255); if (cmp != 0) break }
                if (cmp < 0) low = mid + 1 else if (cmp > 0) high = mid - 1 else { found = mid; break }
            }
            if (found < 0) return null
            raf.seek(offsetsStart + found.toLong() * 4)
            val rawBytes = ByteArray(4); raf.readFully(rawBytes)
            val raw = readUInt(rawBytes, 0)
            val offset = if ((raw and 0x80000000L) != 0L) {
                val slot = raw and 0x7fffffffL
                val pos = largeStart + slot * 8L
                require(slot < maxPackObjectIds && pos + 8 + config.oidBytes <= raf.length()) { "Git pack large offset slot invalid" }
                raf.seek(pos)
                val large = ByteArray(8); raf.readFully(large)
                readULong(large, 0)
            } else raw
            require(offset >= 12) { "Git pack object offset invalid" }
            val objectOffsets = offsetsForPack(packFile, index, config, n, offsetsStart, largeStart)
            val greater = java.util.Arrays.binarySearch(objectOffsets, offset)
            require(greater >= 0) { "Git pack object offset not in pack index" }
            val nextOffset = objectOffsets.getOrNull(greater + 1)
            val pack = File(index.parentFile, index.name.removeSuffix(".idx") + ".pack")
            if (!pack.isFile || pack.length() !in 32..(1024L * 1024 * 1024)) return null
            val packKey = "${pack.canonicalPath}:${config.hashName}"
            val packStat = PackStat(pack.length(), pack.lastModified())
            if (cached(validatedPacks, packKey) != packStat) {
                require(pack.length() <= 128L * 1024 * 1024) { "Git pack exceeds checksum validation limit 128 MiB" }
                val packHeader = ByteArray(12)
                java.io.RandomAccessFile(pack, "r").use { p -> p.readFully(packHeader) }
                require(String(packHeader, 0, 4, Charsets.US_ASCII) == "PACK" && readUInt(packHeader, 4) in 2L..3L) { "Git pack header invalid" }
                val packCount = readUInt(packHeader, 8)
                require(packCount == n.toLong()) { "Git pack/index count mismatch" }
                val checksum = digestPrefix(pack, pack.length() - config.oidBytes, config.hashName)
                java.io.RandomAccessFile(pack, "r").use { p ->
                    p.seek(pack.length() - config.oidBytes)
                    val trailer = ByteArray(config.oidBytes); p.readFully(trailer)
                    require(java.security.MessageDigest.isEqual(checksum, trailer)) { "Git pack checksum mismatch" }
                }
                remember(validatedPacks, packKey, packStat)
            }
            return PackLocation(pack, offset, nextOffset)
        }
    }

    private fun indexForOffset(index: File, pack: File, objectOffset: Long, config: IndexConfig): Pair<PackLocation, String>? {
        if (!index.isFile || index.length() > maxPackIndexBytes) return null
        java.io.RandomAccessFile(index, "r").use { raf ->
            require(raf.length() >= 8 + 256L * 4 + config.oidBytes * 2L)
            val signature = ByteArray(8); raf.readFully(signature)
            require(signature.copyOfRange(0, 4).contentEquals(byteArrayOf(-1, 0x74, 0x4f, 0x63)) && readUInt(signature, 4) == 2L)
            val key = "${index.canonicalPath}:${config.hashName}"
            val stat = PackStat(index.length(), index.lastModified())
            if (cached(validatedIndexes, key) != stat) {
                val digest = digestPrefix(index, raf.length() - config.oidBytes, config.hashName)
                raf.seek(raf.length() - config.oidBytes)
                val trailer = ByteArray(config.oidBytes); raf.readFully(trailer)
                require(java.security.MessageDigest.isEqual(digest, trailer)) { "Git pack index checksum mismatch" }
                remember(validatedIndexes, key, stat)
            }
            raf.seek(8 + 255L * 4)
            val countBytes = ByteArray(4); raf.readFully(countBytes)
            val count = readUInt(countBytes, 0)
            require(count <= maxPackObjectIds) { "Git pack index count exceeds limit" }
            val n = count.toInt()
            val names = 8L + 256L * 4
            val offsets = names + n.toLong() * config.oidBytes + n.toLong() * 8L
            val largeStart = offsets + n.toLong() * 4
            require(largeStart + config.oidBytes * 2L <= raf.length()) { "Git pack index tables truncated" }
            for (i in 0 until n) {
                raf.seek(offsets + i.toLong() * 4)
                val rawBytes = ByteArray(4); raf.readFully(rawBytes)
                val raw = readUInt(rawBytes, 0)
                val actual = if ((raw and 0x80000000L) != 0L) {
                    val slot = raw and 0x7fffffffL
                    val pos = largeStart + slot * 8L
                    require(pos + 8 + config.oidBytes <= raf.length()) { "Git large offset table index invalid" }
                    raf.seek(pos); val large = ByteArray(8); raf.readFully(large); readULong(large, 0)
                } else raw
                if (actual == objectOffset) {
                    val offsetsArray = offsetsForPack(pack, index, config, n, offsets, largeStart)
                    val found = java.util.Arrays.binarySearch(offsetsArray, objectOffset)
                    require(found >= 0) { "OFS base offset missing from pack offset cache" }
                    raf.seek(names + i.toLong() * config.oidBytes)
                    val idBytes = ByteArray(config.oidBytes); raf.readFully(idBytes)
                    return PackLocation(pack, objectOffset, offsetsArray.getOrNull(found + 1)) to idBytes.joinToString("") { "%02x".format(it.toInt() and 255) }
                }
            }
        }
        return null
    }

    private fun locatePackedObject(common: File, objectId: String, config: IndexConfig): PackLocation? {
        val repo = "${common.canonicalPath}:${config.hashName}"
        val filesNow = File(common, "objects/pack").listFiles().orEmpty().filter { it.name.endsWith(".idx") }.sortedBy { it.name }.take(32)
        val filesKey = filesNow.joinToString("|") { "${it.name}:${it.length()}:${it.lastModified()}" }
        val indexFiles = synchronized(packCacheLock) {
            val cached = packIndexLists[repo]
            if (cached != null && cached.joinToString("|") { "${it.name}:${it.length()}:${it.lastModified()}" } == filesKey) cached
            else filesNow.also { rememberIndexList(repo, it) }
        }
        for (index in indexFiles) indexForObjectId(index, objectId.lowercase(), config)?.let { return it }
        return null
    }

    private fun readPackedObject(common: File, location: PackLocation, objectId: String, config: IndexConfig, depth: Int): ByteArray? {
        require(depth <= 32) { "Git pack delta chain 超过 32 层" }
        val pack = location.pack
        require(pack.length() in 32..(1024L * 1024 * 1024)) { "Git pack size invalid or exceeds 1 GiB" }
        java.io.RandomAccessFile(pack, "r").use { raf ->
            require(location.offset in 12 until raf.length() - config.oidBytes) { "Git pack object offset out of bounds" }
            require(raf.length() >= 32)
            raf.seek(0)
            val header = ByteArray(12); raf.readFully(header)
            require(String(header, 0, 4, Charsets.US_ASCII) == "PACK") { "Git pack signature invalid" }
            val version = ((header[4].toInt() and 255) shl 24) or ((header[5].toInt() and 255) shl 16) or ((header[6].toInt() and 255) shl 8) or (header[7].toInt() and 255)
            require(version == 2 || version == 3) { "Git pack version unsupported" }
            raf.seek(location.offset)
            var c = raf.readUnsignedByte()
            val type = (c ushr 4) and 7
            var size = (c and 15).toLong()
            var shift = 4
            while ((c and 0x80) != 0) {
                c = raf.readUnsignedByte()
                size = size or ((c and 0x7f).toLong() shl shift)
                shift += 7
                require(shift <= 60 && size <= 64L * 1024 * 1024) { "packed Git object size exceeds limit" }
            }
            require(size <= 64L * 1024 * 1024) { "packed Git object size exceeds limit" }
            var baseId: String? = null
            var baseOffset: Long? = null
            if (type == 6) {
                var b = raf.readUnsignedByte()
                var distance = (b and 0x7f).toLong()
                while ((b and 0x80) != 0) {
                    b = raf.readUnsignedByte()
                    distance = ((distance + 1) shl 7) or (b and 0x7f).toLong()
                    require(distance <= location.offset) { "OFS delta base offset invalid" }
                }
                baseOffset = location.offset - distance
            } else if (type == 7) {
                val raw = ByteArray(config.oidBytes); raf.readFully(raw)
                baseId = raw.joinToString("") { "%02x".format(it.toInt() and 255) }
            } else require(type in 1..4) { "Unknown packed object type $type" }
            val objectEnd = location.nextOffset ?: (raf.length() - config.oidBytes)
            require(objectEnd in (location.offset + 1)..(raf.length() - config.oidBytes)) { "Git packed object next offset invalid" }
            val compressedStart = raf.filePointer
            val compressedLimit = objectEnd - compressedStart
            require(compressedLimit > 0) { "Git packed object has no compressed data" }
            val inflater = java.util.zip.Inflater()
            val out = java.io.ByteArrayOutputStream()
            try {
                var remaining = compressedLimit
                val input = java.io.BufferedInputStream(object : java.io.InputStream() {
                    override fun read(): Int {
                        if (remaining <= 0) return -1
                        return try { raf.readUnsignedByte().also { remaining-- } } catch (_: java.io.EOFException) { -1 }
                    }
                    override fun read(bytes: ByteArray, off: Int, len: Int): Int {
                        if (remaining <= 0) return -1
                        return try {
                            val n = raf.read(bytes, off, minOf(len.toLong(), remaining).toInt())
                            if (n > 0) remaining -= n
                            n
                        } catch (_: java.io.EOFException) { -1 }
                    }
                })
                val compressed = java.util.zip.InflaterInputStream(input, inflater)
                val buffer = ByteArray(65536)
                while (true) {
                    if (Thread.currentThread().isInterrupted) return null
                    val n = compressed.read(buffer)
                    if (n < 0) break
                    require(out.size().toLong() + n <= 64L * 1024 * 1024) { "packed object inflate limit exceeded" }
                    out.write(buffer, 0, n)
                }
            } finally { inflater.end() }
            val payload = out.toByteArray()
            require(payload.size.toLong() == size) { "packed object size mismatch" }
            if (type in 1..4) {
                val kind = when (type) { 1 -> "commit"; 2 -> "tree"; 3 -> "blob"; else -> "tag" }
                val data = "$kind ${payload.size}\u0000".toByteArray(Charsets.US_ASCII) + payload
                val id = java.security.MessageDigest.getInstance(config.hashName).digest(data).joinToString("") { "%02x".format(it.toInt() and 255) }
                require(id.equals(objectId, true)) { "packed object hash mismatch" }
                return data
            }
            require(depth < 32) { "delta chain too deep" }
            val base = if (baseOffset != null) {
                val index = File(location.pack.parentFile, location.pack.name.removeSuffix(".pack") + ".idx")
                val (baseLocation, rawIndex) = indexForOffset(index, location.pack, baseOffset, config) ?: error("OFS delta base missing in index")
                readPackedObject(common, baseLocation, rawIndex, config, depth + 1) ?: return null
            } else readObjectBytes(common, baseId!!, config, depth + 1) ?: return null
            val zero = base.indexOf(0)
            require(zero > 0)
            val headerText = base.copyOfRange(0, zero).toString(Charsets.US_ASCII)
            val space = headerText.indexOf(' ')
            require(space > 0)
            val baseBody = base.copyOfRange(zero + 1, base.size)
            val result = applyGitDelta(baseBody, payload)
            val kind = headerText.substring(0, space)
            val data = "$kind ${result.size}\u0000".toByteArray(Charsets.US_ASCII) + result
            val id = java.security.MessageDigest.getInstance(config.hashName).digest(data).joinToString("") { "%02x".format(it.toInt() and 255) }
            require(id.equals(objectId, true)) { "delta object hash mismatch" }
            return data
        }
    }


    private fun readObjectBytes(common: File, id: String, config: IndexConfig, depth: Int): ByteArray? {
        val loose = readLooseObject(common, id, config, depth)
        if (loose != null) return "${loose.type} ${loose.body.size}\u0000".toByteArray(Charsets.US_ASCII) + loose.body
        val location = locatePackedObject(common, id, config) ?: return null
        return readPackedObject(common, location, id, config, depth)
    }

    private fun applyGitDelta(base: ByteArray, delta: ByteArray): ByteArray {
        var at = 0
        fun varInt(): Long {
            var shift = 0
            var value = 0L
            while (true) {
                require(at < delta.size && shift <= 56) { "delta varint invalid" }
                val b = delta[at++].toInt() and 255
                value = value or ((b and 0x7f).toLong() shl shift)
                if ((b and 0x80) == 0) return value
                shift += 7
            }
        }
        val baseSize = varInt(); require(baseSize == base.size.toLong())
        val resultSize = varInt(); require(resultSize <= 64L * 1024 * 1024)
        val out = java.io.ByteArrayOutputStream(resultSize.toInt())
        while (at < delta.size) {
            val op = delta[at++].toInt() and 255
            if ((op and 0x80) != 0) {
                var offset = 0; var size = 0
                if ((op and 0x01) != 0) offset = offset or (delta[at++].toInt() and 255)
                if ((op and 0x02) != 0) offset = offset or ((delta[at++].toInt() and 255) shl 8)
                if ((op and 0x04) != 0) offset = offset or ((delta[at++].toInt() and 255) shl 16)
                if ((op and 0x08) != 0) offset = offset or ((delta[at++].toInt() and 255) shl 24)
                if ((op and 0x10) != 0) size = size or (delta[at++].toInt() and 255)
                if ((op and 0x20) != 0) size = size or ((delta[at++].toInt() and 255) shl 8)
                if ((op and 0x40) != 0) size = size or ((delta[at++].toInt() and 255) shl 16)
                if (size == 0) size = 0x10000
                require(offset >= 0 && size >= 0 && offset + size <= base.size && out.size().toLong() + size <= resultSize)
                out.write(base, offset, size)
            } else {
                require(op > 0 && at + op <= delta.size && out.size().toLong() + op <= resultSize) { "delta insert invalid" }
                out.write(delta, at, op); at += op
            }
        }
        require(out.size().toLong() == resultSize) { "delta result size mismatch" }
        return out.toByteArray()
    }

    private fun readUInt(bytes: ByteArray, offset: Int): Long =
        ((bytes[offset].toLong() and 255) shl 24) or ((bytes[offset + 1].toLong() and 255) shl 16) or
            ((bytes[offset + 2].toLong() and 255) shl 8) or (bytes[offset + 3].toLong() and 255)
    private fun readULong(bytes: ByteArray, offset: Int): Long = (readUInt(bytes, offset) shl 32) or readUInt(bytes, offset + 4)

    /** Read a verified loose object, then a non-delta packed object by v2 pack index offset. */
    private fun readLooseObject(common: File, objectId: String, config: IndexConfig, depth: Int = 0): GitObject? {
        if (!oid.matches(objectId) || objectId.length != config.oidBytes * 2) return null
        val objects = File(common, "objects")
        val file = File(File(objects, objectId.substring(0, 2)), objectId.substring(2))
        val decoded = if (file.isFile && file.canonicalFile == file.absoluteFile.normalize()) {
            require(file.length() <= 64L * 1024 * 1024) { "Git object 超过 64 MiB" }
            java.util.zip.InflaterInputStream(file.inputStream()).use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(65536)
                while (true) {
                    if (Thread.currentThread().isInterrupted) return null
                    val n = input.read(buffer)
                    if (n < 0) break
                    require(out.size().toLong() + n <= 64L * 1024 * 1024) { "解压 Git object 超过 64 MiB" }
                    out.write(buffer, 0, n)
                }
                out.toByteArray()
            }
        } else {
            require(depth < 32) { "Git pack delta chain 超过 32 层" }
            val location = locatePackedObject(common, objectId, config) ?: return null
            readPackedObject(common, location, objectId, config, depth) ?: return null
        }
        val zero = decoded.indexOf(0)
        require(zero in 1 until decoded.size) { "Git object header invalid" }
        val header = decoded.copyOfRange(0, zero).toString(Charsets.US_ASCII).split(' ', limit = 2)
        require(header.size == 2 && header[0] in setOf("blob", "tree", "commit", "tag")) { "Git object type invalid" }
        val body = decoded.copyOfRange(zero + 1, decoded.size)
        require(header[1].toLongOrNull() == body.size.toLong()) { "Git object size mismatch" }
        val digest = java.security.MessageDigest.getInstance(config.hashName).digest(decoded).joinToString("") { "%02x".format(it.toInt() and 255) }
        require(digest.equals(objectId, ignoreCase = true)) { "Git object hash mismatch" }
        return GitObject(header[0], body)
    }

    private fun resolveCommit(common: File, startId: String, config: IndexConfig, maxCommits: Int = 100): List<Commit> {
        val commits = ArrayList<Commit>()
        val seen = HashSet<String>()
        var id = startId
        while (commits.size < maxCommits && seen.add(id)) {
            val obj = readLooseObject(common, id, config) ?: break
            val commitObj = if (obj.type == "tag") {
                val target = obj.body.toString(Charsets.UTF_8).lineSequence().firstOrNull { it.startsWith("object ") }?.removePrefix("object ") ?: break
                readLooseObject(common, target, config)?.takeIf { it.type == "commit" } ?: break
            } else obj.takeIf { it.type == "commit" } ?: break
            val headerEnd = commitObj.body.indexOfSlice(byteArrayOf(10, 10))
            if (headerEnd < 0) break
            val header = commitObj.body.copyOfRange(0, headerEnd).toString(Charsets.UTF_8)
            val treeId = header.lineSequence().firstOrNull { it.startsWith("tree ") }?.removePrefix("tree ") ?: break
            val parents = header.lineSequence().filter { it.startsWith("parent ") }.map { it.removePrefix("parent ") }.toList()
            val authorLine = header.lineSequence().firstOrNull { it.startsWith("author ") }.orEmpty().removePrefix("author ")
            val author = authorLine.substringBeforeLast(' ').substringBeforeLast(' ').substringBefore('<').trim().ifEmpty { "unknown" }
            val timestamp = authorLine.substringAfter('>', "").trim().substringBefore(' ').toLongOrNull() ?: 0L
            val message = commitObj.body.copyOfRange(headerEnd + 2, commitObj.body.size).toString(Charsets.UTF_8).trim()
            commits += Commit(id, treeId, parents, author, message.lineSequence().firstOrNull().orEmpty().take(240), timestamp)
            id = parents.firstOrNull() ?: break
        }
        return commits
    }

    private fun ByteArray.indexOfSlice(value: ByteArray): Int {
        if (value.isEmpty()) return 0
        for (i in 0..size - value.size) if (value.indices.all { this[i + it] == value[it] }) return i
        return -1
    }

    private fun readTree(common: File, rootId: String, config: IndexConfig, warnings: MutableList<String>): List<TreeEntry> {
        val output = ArrayList<TreeEntry>()
        fun walk(id: String, prefix: String, depth: Int) {
            require(depth <= 64 && output.size <= 100_000) { "Git tree 扫描超过上限" }
            val obj = readLooseObject(common, id, config)
            if (obj == null) { warnings += "Git tree object $id 在 loose objects 不可用（可能在 packfile）"; return }
            require(obj.type == "tree") { "Git tree entry does not reference tree object" }
            var at = 0
            while (at < obj.body.size) {
                var sp = at
                while (sp < obj.body.size && obj.body[sp] != 32.toByte()) sp++
                require(sp < obj.body.size && sp > at)
                var nul = sp + 1
                while (nul < obj.body.size && obj.body[nul] != 0.toByte()) nul++
                require(nul < obj.body.size && nul > sp)
                val mode = obj.body.copyOfRange(at, sp).toString(Charsets.US_ASCII)
                val name = obj.body.copyOfRange(sp + 1, nul).toString(Charsets.UTF_8)
                val oidStart = nul + 1
                require(oidStart + config.oidBytes <= obj.body.size)
                val childId = obj.body.copyOfRange(oidStart, oidStart + config.oidBytes).joinToString("") { "%02x".format(it.toInt() and 255) }
                val path = if (prefix.isEmpty()) name else "$prefix/$name"
                val kind = when (mode) { "40000", "040000" -> "tree"; "160000" -> "gitlink"; "120000" -> "symlink"; else -> "blob" }
                output += TreeEntry(path, mode, childId, kind)
                if (kind == "tree") walk(childId, path, depth + 1)
                at = oidStart + config.oidBytes
            }
        }
        walk(rootId, "", 0)
        return output.sortedBy { it.path }
    }

    private fun gitBlobId(file: File, config: IndexConfig, maxBytes: Long = 64L * 1024 * 1024): String? {
        if (file.length() > maxBytes) return null
        val digest = java.security.MessageDigest.getInstance(config.hashName)
        val size = file.length()
        digest.update("blob $size\u0000".toByteArray(Charsets.US_ASCII))
        file.inputStream().use { input ->
            val buffer = ByteArray(65536)
            var total = 0L
            while (true) {
                if (Thread.currentThread().isInterrupted) return null
                val n = input.read(buffer)
                if (n < 0) break
                total += n
                if (total > maxBytes) return null
                digest.update(buffer, 0, n)
            }
            if (total != size) return null
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    /** Git index v2/v3/v4, bounded parser. Index v4 path compression is supported. */
    private fun readIndex(metadata: File, warnings: MutableList<String>, config: IndexConfig): List<IndexEntry> {
        val index = File(metadata, "index")
        if (!index.isFile) return emptyList()
        require(index.length() <= 64L * 1024 * 1024) { "Git index 超过 64 MiB" }
        val data = index.readBytes()
        require(data.size >= 32 && String(data, 0, 4, Charsets.US_ASCII) == "DIRC") { "Git index 签名无效" }
        fun intAt(offset: Int): Long = ((data[offset].toLong() and 255) shl 24) or ((data[offset + 1].toLong() and 255) shl 16) or
            ((data[offset + 2].toLong() and 255) shl 8) or (data[offset + 3].toLong() and 255)
        val version = intAt(4).toInt()
        require(version in 2..4) { "Git index 版本 $version 未支持" }
        val count = intAt(8).toInt()
        require(count in 0..500_000) { "Git index 条目超过上限" }
        val oidBytes = config.oidBytes
        val checksum = java.security.MessageDigest.getInstance(config.hashName)
            .digest(data.copyOfRange(0, data.size - oidBytes))
        require(java.security.MessageDigest.isEqual(checksum, data.copyOfRange(data.size - oidBytes, data.size))) { "Git index 校验和不匹配" }
        val end = data.size - oidBytes
        var offset = 12
        var previousPathBytes = ByteArray(0)
        val entries = ArrayList<IndexEntry>(count)
        fun readVarInt(): Int {
            require(offset < end)
            var b = data[offset++].toInt() and 255
            var value = b and 0x7f
            while ((b and 0x80) != 0) {
                require(offset < end && value <= (Int.MAX_VALUE shr 7))
                b = data[offset++].toInt() and 255
                value = ((value + 1) shl 7) or (b and 0x7f)
            }
            return value
        }
        repeat(count) {
            val entryStart = offset
            require(offset + 40 + oidBytes + 2 <= end) { "Git index 条目截断" }
            val rawMode = intAt(offset + 24).toInt()
            val mode = when (rawMode) {
                0x81a4 -> "100644"
                0x81ed -> "100755"
                0x8d80 -> "120000"
                0x41ed -> "040000"
                else -> "%06o".format(rawMode)
            }
            val oidStart = offset + 40
            val flagsOffset = oidStart + oidBytes
            val flags = ((data[flagsOffset].toInt() and 255) shl 8) or (data[flagsOffset + 1].toInt() and 255)
            val stage = (flags ushr 12) and 3
            val extended = (flags and 0x4000) != 0
            var extendedFlags = 0
            var nameOffset = flagsOffset + 2
            require(nameOffset <= end)
            if (extended) {
                require(nameOffset + 2 <= end) { "Git index extended flags truncated" }
                extendedFlags = ((data[nameOffset].toInt() and 255) shl 8) or (data[nameOffset + 1].toInt() and 255)
                nameOffset += 2
            }
            val pathBytes = if (version == 4) {
                offset = nameOffset
                val removeBytes = readVarInt()
                require(removeBytes <= previousPathBytes.size) { "Git index v4 prefix exceeds previous path" }
                val suffixStart = offset
                while (offset < end && data[offset] != 0.toByte()) offset++
                require(offset < end) { "Git index v4 path is unterminated" }
                val suffix = data.copyOfRange(suffixStart, offset)
                offset++
                previousPathBytes.copyOf(previousPathBytes.size - removeBytes) + suffix
            } else {
                var zero = nameOffset
                while (zero < end && data[zero] != 0.toByte()) zero++
                require(zero < end)
                val bytes = data.copyOfRange(nameOffset, zero)
                offset = zero + 1
                while ((offset - entryStart) % 8 != 0) { require(offset < end); offset++ }
                bytes
            }
            previousPathBytes = pathBytes
            val path = try {
                Charsets.UTF_8.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                    .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(pathBytes)).toString()
            } catch (_: Exception) { error("Git index path contains invalid UTF-8") }
            require(path.isNotEmpty() && !path.startsWith("/") && path.split('/').none { it == ".." || it.isEmpty() }) { "Git index 路径无效" }
            val objectId = data.copyOfRange(entryStart + 40, entryStart + 40 + oidBytes).joinToString("") { "%02x".format(it.toInt() and 255) }
            entries += IndexEntry(mode, objectId, stage, path, skipWorktree = (extendedFlags and 0x4000) != 0,
                assumeUnchanged = (flags and 0x8000) != 0)
        }
        if (offset != end) warnings += "Git index 含扩展数据或未知尾部；忽略扩展状态"
        return entries
    }

    private data class IgnoreRule(val base: String, val pattern: Regex, val negated: Boolean, val directoryOnly: Boolean)

    private fun ignoreRegex(raw: String): Regex {
        val out = StringBuilder("^")
        var i = 0
        while (i < raw.length) {
            when {
                raw.startsWith("**/", i) -> { out.append("(?:.*/)?"); i += 3 }
                raw.startsWith("/**/", i) -> { out.append("(?:/.*/)?"); i += 4 }
                raw[i] == '*' -> { out.append("[^/]*"); i++ }
                raw[i] == '?' -> { out.append("[^/]"); i++ }
                raw[i] == '[' -> {
                    val end = raw.indexOf(']', i + 1)
                    if (end > i) { out.append(raw.substring(i, end + 1)); i = end + 1 } else { out.append("\\\\["); i++ }
                }
                else -> { out.append(Regex.escape(raw[i].toString())); i++ }
            }
        }
        return Regex(out.append("$").toString())
    }

    private fun readIgnoreRules(dir: File, root: File, warnings: MutableList<String>): List<IgnoreRule> {
        val file = File(dir, ".gitignore")
        if (!file.isFile || file.length() > 1024 * 1024) return emptyList()
        val base = root.toPath().relativize(dir.toPath()).toString().replace(File.separatorChar, '/')
        return runCatching {
            file.readLines(Charsets.UTF_8).asSequence().take(2000).mapNotNull { raw ->
                var line = raw.trimEnd('\r')
                if (line.isBlank() || line.startsWith("#")) return@mapNotNull null
                var negated = false
                if (line.startsWith("\\!")) line = line.substring(1)
                else if (line.startsWith("!")) { negated = true; line = line.substring(1) }
                line = line.trim().replace('\\', '/')
                if (line.isBlank()) return@mapNotNull null
                val directoryOnly = line.endsWith('/')
                line = line.trimEnd('/')
                if (line.isBlank()) return@mapNotNull null
                val hasSlash = line.contains('/')
                IgnoreRule(base, ignoreRegex(if (hasSlash) line else "**/$line"), negated, directoryOnly)
            }.toList()
        }.getOrElse { warnings += "无法读取 .gitignore：${file.path}"; emptyList() }
    }

    private fun ignored(path: String, isDirectory: Boolean, rules: List<IgnoreRule>): Boolean {
        var state = false
        for (rule in rules) {
            val relative = if (rule.base.isEmpty()) path else path.removePrefix("${rule.base}/")
            if (relative == path && rule.base.isNotEmpty()) continue
            val candidate = if (rule.pattern.pattern.contains("(?:^|/)") && !rule.pattern.pattern.startsWith("^(?:^|/)") ) path else relative
            if (rule.directoryOnly && !isDirectory) continue
            if (rule.pattern.matches(candidate) || (!rule.directoryOnly && rule.pattern.matches(relative))) state = !rule.negated
        }
        return state
    }

    private fun inspectIndexAndFiles(root: File, metadata: File, config: IndexConfig, headTree: Map<String, TreeEntry>, warnings: MutableList<String>): Worktree {
        val indexEntries = try { readIndex(metadata, warnings, config) } catch (error: Exception) {
            warnings += "Git index 无法读取：${error.message}"
            return Worktree(emptyList(), false, 0)
        }
        val indexed = indexEntries.groupBy { it.path }
        val stageZero = indexEntries.filter { it.stage == 0 }.groupBy { it.path }.mapValues { (_, entries) -> entries.first() }
        val allIndex = indexEntries.groupBy { it.path }
        if (indexEntries.any { it.skipWorktree }) warnings += "index 包含 skip-worktree 标记；扫描范围可能不完整（sparse checkout未展开）"
        if (indexEntries.any { it.assumeUnchanged }) warnings += "index 包含 assume-unchanged 标记；相关工作区差异不保证显示"
        fun staged(path: String, entry: IndexEntry?): String {
            val head = headTree[path]
            val stages = allIndex[path].orEmpty().filter { it.stage != 0 }.map { it.stage }.distinct().sorted()
            if (stages.isNotEmpty()) return "unmerged stages ${stages.joinToString(",")}" 
            if (entry == null) return if (head == null) "未暂存" else "staged deleted"
            return when {
                head == null -> "staged added"
                entry.objectId.equals(head.objectId, ignoreCase = true) && entry.mode == head.mode -> "staged clean"
                entry.objectId.equals(head.objectId, ignoreCase = true) -> "staged mode-changed"
                else -> "staged modified"
            }
        }
        val ignoreCache = HashMap<String, List<IgnoreRule>>()
        fun rulesFor(dir: File): List<IgnoreRule> = ignoreCache.getOrPut(dir.canonicalPath) { readIgnoreRules(dir, root, warnings) }
        fun rulesForPath(dir: File): List<IgnoreRule> {
            val chain = ArrayList<File>(); var current: File? = dir
            while (current != null && current.canonicalFile.path.startsWith(root.canonicalPath)) { chain += current; if (current == root) break; current = current.parentFile }
            return chain.asReversed().flatMap { rulesFor(it) }
        }
        val seen = HashSet<String>()
        val findings = ArrayList<WorktreeEntry>()
        var scanned = 0
        var complete = true
        fun walk(dir: File, depth: Int) {
            if (!complete) return
            if (depth > 64) { warnings += "工作区扫描达到 64 层：${dir.path}"; complete = false; return }
            val children = dir.listFiles()
            if (children == null) { warnings += "无法列出工作区目录：${dir.path}"; complete = false; return }
            for (file in children.sortedBy { it.name }) {
                if (file.name == ".git") continue
                if (++scanned > 100_000) { warnings += "工作区扫描达到 100000 项上限"; complete = false; return }
                if (Files.isSymbolicLink(file.toPath()) || file.canonicalFile != file.absoluteFile.normalize()) {
                    warnings += "跳过工作区链接：${file.path}"; continue
                }
                val relative = root.toPath().relativize(file.toPath()).toString().replace(File.separatorChar, '/')
                val entry = indexed[relative]
                val ignoreRules = rulesForPath(file.parentFile ?: root)
                val isIgnored = entry == null && ignored(relative, file.isDirectory, ignoreRules)
                if (file.isDirectory) {
                    if (isIgnored) continue
                    if (entry != null) {
                        seen += relative
                        val primary = entry.first()
                        findings += WorktreeEntry(relative, primary.mode, primary.objectId, primary.stage, "目录（index 项类型可能不同）", staged(relative, stageZero[relative]))
                    }
                    walk(file, depth + 1)
                } else if (file.isFile) {
                    seen += relative
                    findings += if (entry == null) WorktreeEntry(relative, null, null, null,
                        if (isIgnored) "已忽略（来自 .gitignore；只读摘要）" else "未跟踪候选（仅应用工作区 .gitignore 子集）", staged(relative, stageZero[relative]))
                    else {
                        val primary = entry.first()
                        val state = when {
                            entry.any { it.stage != 0 } -> "index 冲突项"
                            primary.skipWorktree -> "skip-worktree；工作区比较跳过"
                            primary.assumeUnchanged -> "assume-unchanged；工作区比较跳过"
                            config.filter != null -> "存在于工作区；配置 clean filter，内容比较未知"
                            file.length() > 64L * 1024 * 1024 -> "存在于工作区；超过哈希上限 64 MiB"
                            else -> {
                                val beforeAttrs = runCatching { Files.readAttributes(file.toPath(), java.nio.file.attribute.BasicFileAttributes::class.java) }.getOrNull()
                                val id = runCatching { gitBlobId(file, config) }.getOrNull()
                                val afterAttrs = runCatching { Files.readAttributes(file.toPath(), java.nio.file.attribute.BasicFileAttributes::class.java) }.getOrNull()
                                if (beforeAttrs == null || afterAttrs == null || beforeAttrs.size() != afterAttrs.size() ||
                                    beforeAttrs.lastModifiedTime() != afterAttrs.lastModifiedTime() || beforeAttrs.fileKey() != afterAttrs.fileKey())
                                    "存在于工作区；读取期间文件发生变化，状态未知"
                                else if (id == null) "存在于工作区；哈希读取失败或超过 64 MiB"
                                else if (id.equals(primary.objectId, ignoreCase = true)) "工作区与 index 内容相同（blob 哈希匹配）"
                                else "工作区内容不同于 index（blob 哈希不匹配）"
                            }
                        }
                        WorktreeEntry(relative, primary.mode, primary.objectId, primary.stage, state, staged(relative, stageZero[relative]))
                    }
                }
            }
        }
        walk(root, 0)
        for ((path, entries) in indexed) if (path !in seen) {
            val primary = entries.first()
            findings += WorktreeEntry(path, primary.mode, primary.objectId, primary.stage,
                if (entries.any { it.stage != 0 }) "index 冲突项；工作区缺失" else "工作区缺失（删除候选）", staged(path, stageZero[path]))
        }
        findings += indexEntries.filter { it.stage != 0 }.map { WorktreeEntry(it.path, it.mode, it.objectId, it.stage, "index 冲突阶段 ${it.stage}", "unmerged stage ${it.stage}") }
        val anyIndexed = indexed.keys
        for ((path, head) in headTree) if (path !in anyIndexed && path !in seen) {
            findings += WorktreeEntry(path, head.mode, head.objectId, 0, "工作区缺失（删除候选）", "staged deleted")
        }
        return Worktree(findings.distinctBy { Triple(it.path, it.stage, it.worktree) }.sortedBy { it.path }, complete, scanned)
    }

    fun inspect(root: File): Overview {
        val base = root.canonicalFile
        require(base.isDirectory) { "请选择本地目录" }
        val marker = File(base, ".git")
        val metadata = if (marker.isDirectory) marker.canonicalFile else {
            val pointer = text(marker).trim()
            require(pointer.startsWith("gitdir: ") && '\n' !in pointer && '\r' !in pointer) { "无效的 .git 指针" }
            File(pointer.removePrefix("gitdir: ")).let { if (it.isAbsolute) it else File(base, it.path) }.canonicalFile
        }
        require(metadata.isDirectory) { "Git 元数据目录不存在" }
        val commonFile = File(metadata, "commondir")
        val common = if (commonFile.isFile) {
            val value = text(commonFile).trim()
            require(value.isNotEmpty() && '\n' !in value && '\r' !in value) { "无效的 commondir" }
            File(value).let { if (it.isAbsolute) it else File(metadata, value) }.canonicalFile
        } else metadata
        require(common.isDirectory) { "Git 公共元数据目录不存在" }
        val warnings = ArrayList<String>()
        val refs = sortedMapOf<String, String>()
        val packed = File(common, "packed-refs")
        if (packed.exists()) {
            text(packed, 1024 * 1024).lineSequence().forEach { line ->
                if (line.isNotEmpty() && !line.startsWith("#") && !line.startsWith("^")) {
                    val fields = line.split(' ', limit = 2)
                    if (fields.size == 2 && oid.matches(fields[0]) && fields[1].startsWith("refs/heads/") && refPath(fields[1])) {
                        require(refs.size < 10000) { "分支数超过 10000" }
                        refs[fields[1]] = fields[0]
                    }
                }
            }
        }
        val heads = File(common, "refs/heads")
        var visited = 0
        fun walk(dir: File, depth: Int) {
            require(depth <= 32) { "引用目录过深" }
            val children = dir.listFiles() ?: error("无法读取引用目录")
            for (file in children.sortedBy { it.name }) {
                require(++visited <= 10000) { "引用项超过 10000" }
                if (file.absoluteFile.normalize() != file.canonicalFile) { warnings.add("跳过符号链接引用：${file.name}"); continue }
                if (file.isDirectory) walk(file, depth + 1)
                else if (file.isFile) {
                    val ref = "refs/heads/" + file.relativeTo(heads).invariantSeparatorsPath
                    val value = text(file).trim()
                    if (refPath(ref) && oid.matches(value)) refs[ref] = value
                    else warnings.add("跳过非直接对象引用：$ref")
                }
            }
        }
        if (heads.exists()) {
            if (heads.absoluteFile.normalize() == heads.canonicalFile && heads.isDirectory) walk(heads, 0)
            else warnings.add("跳过链接或无效的 refs/heads")
        }
        val rawHead = text(File(metadata, "HEAD")).trim()
        val head = if (rawHead.startsWith("ref: ")) {
            val ref = rawHead.removePrefix("ref: ")
            require(refPath(ref)) { "HEAD 引用无效" }
            "${ref.removePrefix("refs/heads/")} · ${refs[ref] ?: "未解析（可能尚无提交或采用其他引用后端）"}"
        } else {
            require(oid.matches(rawHead)) { "HEAD 格式不受支持" }
            "游离 HEAD · $rawHead"
        }
        val format = indexConfig(metadata)
        val headId = if (rawHead.startsWith("ref: ")) refs[rawHead.removePrefix("ref: ")] else rawHead
        val commits = headId?.let { resolveCommit(common, it, format) }.orEmpty()
        if (commits.isEmpty() && headId != null) warnings += "HEAD commit object 在 loose/pack objects 不可用（可能尚无提交或 pack 不支持）"
        val tree = commits.firstOrNull()?.let { readTree(common, it.treeId, format, warnings) }.orEmpty()
        val treeMap = tree.associateBy { it.path }
        val worktree = inspectIndexAndFiles(base, metadata, format, treeMap, warnings)
        warnings += "提交日志采用 first-parent，最多 100 条；对象支持 loose 与受限 pack v2/v3。超限、损坏或不支持格式会警告，不保证所有扩展 pack/object backend。"
        warnings.add("工作区文件使用有限大小上限计算 Git blob id；仅应用各级 .gitignore 的有界字面量/glob子集，不读取 global excludes、info/exclude 或 attributes；clean/smudge filters、sparse checkout、子模块、大小写/Unicode折叠和完整重命名规则仍未实现。未跟踪状态是候选，不是完整 git status。不支持 reftable。")
        return Overview(base, metadata, head, refs.map { Branch(it.key.removePrefix("refs/heads/"), it.value) }, warnings, worktree, commits, tree)
    }
}
