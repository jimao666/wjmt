package com.suibian.sunfile.data

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.attribute.BasicFileAttributes

data class DirectoryPairEntry(val path: String, val state: String, val left: String, val right: String)

/** 本地目录只读精确对比。不跟随链接；无法读取的条目绝不当成一致。 */
object DirectoryCompare {
    private data class Entry(val file: File, val attrs: BasicFileAttributes)
    private fun attributes(file: File) = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java, NOFOLLOW_LINKS)
    private fun unchanged(a: BasicFileAttributes, b: BasicFileAttributes) =
        a.size() == b.size() && a.lastModifiedTime() == b.lastModifiedTime() && a.fileKey() == b.fileKey()

    fun report(left: File, right: File): String {
        val warnings = ArrayList<String>()
        fun scan(root: File): Map<String, Entry> {
            val result = sortedMapOf<String, Entry>()
            fun walk(dir: File, depth: Int) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException("目录对比已取消")
                if (depth > 128) { warnings.add("达到深度上限：${dir.path}"); return }
                val files = dir.listFiles()
                if (files == null) { warnings.add("无法列出目录：${dir.path}"); return }
                for (file in files) {
                    if (result.size >= 100000) { warnings.add("达到 100000 项扫描上限：${root.path}"); return }
                    val attrs = try { attributes(file) } catch (e: Exception) {
                        warnings.add("无法读取：${file.path}（${e.message}）"); continue
                    }
                    if (attrs.isSymbolicLink || (!attrs.isDirectory && !attrs.isRegularFile)) {
                        warnings.add("跳过链接或特殊文件：${file.path}"); continue
                    }
                    val path = root.toPath().relativize(file.toPath()).toString()
                    result[path] = Entry(file, attrs)
                    if (attrs.isDirectory) walk(file, depth + 1)
                }
            }
            val attrs = attributes(root)
            require(attrs.isDirectory && !attrs.isSymbolicLink) { "请选择本地真实目录：${root.path}" }
            walk(root, 0)
            return result
        }
        val a = scan(left)
        val b = scan(right)
        val body = StringBuilder()
        var changed = 0
        var only = 0
        var equal = 0
        for (path in (a.keys + b.keys).sorted()) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException("目录对比已取消")
            val x = a[path]
            val y = b[path]
            when {
                x == null -> { body.append("仅右侧  $path\n"); only++ }
                y == null -> { body.append("仅左侧  $path\n"); only++ }
                x.attrs.isDirectory != y.attrs.isDirectory -> { body.append("类型不同  $path\n"); changed++ }
                !x.attrs.isDirectory -> {
                    try {
                        val same = sameBytes(x.file, y.file)
                        check(unchanged(x.attrs, attributes(x.file)) && unchanged(y.attrs, attributes(y.file))) {
                            "对比期间文件发生变化"
                        }
                        if (same) equal++ else { body.append("内容不同  $path\n"); changed++ }
                    } catch (e: InterruptedException) { throw e }
                    catch (e: Exception) { warnings.add("无法确认：$path（${e.message}）") }
                }
            }
        }
        return buildString {
            append("对比 ${left.absolutePath}\n与　 ${right.absolutePath}\n\n")
            append("校验方式：逐字节读取，不以大小相同判断一致；只读、不执行同步。\n\n")
            append(body)
            append("\n共 ${a.size} / ${b.size} 项，仅一侧 $only 项，内容/类型不同 $changed 项，已确认相同文件 $equal 项\n")
            if (warnings.isNotEmpty()) {
                append("\n⚠ 对比不完整：${warnings.size} 条异常或跳过记录，不能据此认定目录一致。\n")
                warnings.take(200).forEach { append(it).append('\n') }
                if (warnings.size > 200) append("其余记录已省略\n")
            }
            append("\n扫描不是文件系统快照；对比结束后文件仍可能变化。")
        }
    }

    private fun sameBytes(a: File, b: File): Boolean {
        if (a.length() != b.length()) return false
        return a.inputStream().buffered().use { x ->
            b.inputStream().buffered().use { y ->
                val bx = ByteArray(65536)
                val by = ByteArray(65536)
                while (true) {
                    if (Thread.currentThread().isInterrupted) throw InterruptedException("目录对比已取消")
                    fun fill(input: java.io.InputStream, buffer: ByteArray): Int {
                        var count = 0
                        while (count < buffer.size) {
                            val n = input.read(buffer, count, buffer.size - count)
                            if (n < 0) break
                            if (n == 0) throw java.io.IOException("读取未前进")
                            count += n
                        }
                        return count
                    }
                    val nx = fill(x, bx)
                    val ny = fill(y, by)
                    if (nx != ny) return false
                    if (nx == 0) return true
                    for (i in 0 until nx) if (bx[i] != by[i]) return false
                }
                @Suppress("UNREACHABLE_CODE") false
            }
        }
    }
    /** Structured read-only entries for side-by-side UI. state: same/diff/left/right/type. */
    fun pairEntries(left: File, right: File): List<DirectoryPairEntry> {
        val warnings = mutableListOf<String>()
        fun scan(root: File): Map<String, Entry> {
            val result = sortedMapOf<String, Entry>()
            fun walk(dir: File, depth: Int) {
                check(!Thread.currentThread().isInterrupted) { "目录对比已取消" }
                if (depth > 128) { warnings += "达到深度上限：${dir.path}"; return }
                for (file in dir.listFiles() ?: error("无法列出目录：$dir")) {
                    if (result.size >= 100000) { warnings += "达到100000项上限"; return }
                    val attrs = try { attributes(file) } catch (e: Exception) { warnings += "无法读取：${file.path}"; continue }
                    if (attrs.isSymbolicLink || (!attrs.isDirectory && !attrs.isRegularFile)) { warnings += "跳过链接或特殊文件：${file.path}"; continue }
                    val path = root.toPath().relativize(file.toPath()).toString().replace(File.separatorChar, '/')
                    result[path] = Entry(file, attrs)
                    if (attrs.isDirectory) walk(file, depth + 1)
                }
            }
            val attrs = attributes(root)
            require(attrs.isDirectory && !attrs.isSymbolicLink) { "请选择本地真实目录：${root.path}" }
            walk(root, 0)
            return result
        }
        val a = scan(left); val b = scan(right)
        return (a.keys + b.keys).toSortedSet().map { path ->
            val x = a[path]; val y = b[path]
            when {
                x == null && y != null -> DirectoryPairEntry(path, "right", "", if (y.attrs.isDirectory) "目录" else "${y.attrs.size()} B")
                x != null && y == null -> DirectoryPairEntry(path, "left", if (x.attrs.isDirectory) "目录" else "${x.attrs.size()} B", "")
                x!!.attrs.isDirectory != y!!.attrs.isDirectory -> DirectoryPairEntry(path, "type", if (x.attrs.isDirectory) "目录" else "文件", if (y.attrs.isDirectory) "目录" else "文件")
                x.attrs.isDirectory -> DirectoryPairEntry(path, "same", "目录", "目录")
                else -> {
                    val same = sameBytes(x.file, y.file)
                    DirectoryPairEntry(path, if (same) "same" else "diff", "${x.attrs.size()} B", "${y.attrs.size()} B")
                }
            }
        }
    }

}
