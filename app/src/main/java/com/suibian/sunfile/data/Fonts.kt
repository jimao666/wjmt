package com.suibian.sunfile.data

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import java.io.File
import java.util.zip.ZipFile

/**
 * 字体库。
 *
 * 应用内置字体与用户自选字体走同一条路：所有字体文件都被复制到
 * `files/fonts/` 下，偏好里只存绝对路径。
 * 支持直接选 .ttf / .otf / .ttc，也支持一次选一个字体压缩包（.zip）——
 * 包内所有字体都会被解出来。文件类型以文件头判断，不依赖后缀名，
 * 因为很多文件管理器的 content:// 不给出可靠的文件名。
 */
object Fonts {

    /** 一项已安装字体 */
    data class Item(
        val file: File,
        val name: String,
        val size: Long
    )

    /**
     * 随包内置的字体。
     *
     * 内置字体不走 `files/fonts`，直接放在 `assets/fonts` 里，随 APK 一起分发，
     * 用户不需要导入，也删不掉 —— 换机型、清数据都还在。
     */
    data class Builtin(
        val id: String,
        val label: String,
        /** assets 内的相对路径 */
        val asset: String
    )

    val BUILTIN: List<Builtin> = listOf(
        Builtin(id = "ruanmengti", label = "软萌体", asset = "fonts/RuanMengTi.ttf")
    )

    fun builtin(id: String? = null): Builtin? =
        if (id.isNullOrBlank()) BUILTIN.firstOrNull() else BUILTIN.firstOrNull { it.id == id }

    private const val MIN_BYTES = 2048L
    private const val MAX_FONT_BYTES = 48L shl 20

    fun dir(context: Context): File = File(context.filesDir, "fonts").apply { mkdirs() }

    fun installed(context: Context): List<Item> =
        dir(context).listFiles()
            ?.filter { it.isFile && isFont(it.name) && it.length() > MIN_BYTES }
            ?.sortedBy { it.name.lowercase() }
            ?.map { Item(it, displayName(it), it.length()) }
            ?: emptyList()

    fun isFont(name: String): Boolean {
        val n = name.lowercase()
        return n.endsWith(".ttf") || n.endsWith(".otf") || n.endsWith(".ttc")
    }

    fun displayName(file: File): String =
        file.nameWithoutExtension.replace('_', ' ').replace('-', ' ').trim().ifBlank { "未命名字体" }

    /** 字体是否真的能被系统加载：坏文件 / 只改了后缀的都会在这里被挡下 */
    private fun valid(file: File): Boolean = runCatching {
        file.length() > MIN_BYTES && Typeface.createFromFile(file) != null
    }.getOrDefault(false)

    /**
     * 导入一个字体文件或字体压缩包。
     * 返回导入成功的字体；压缩包里没有任何可用字体时返回失败原因。
     */
    fun import(context: Context, uri: Uri): Result<List<Item>> = runCatching {
        val resolver = context.contentResolver
        val shownName = queryName(context, uri) ?: "font"
        val target = dir(context)

        // 先整份复制到缓存：既能判断文件头，也避免重复打开 content://
        val tmp = File(context.cacheDir, "font-import-${System.currentTimeMillis()}.bin")
        resolver.openInputStream(uri)?.use { input ->
            tmp.outputStream().use { out -> input.copyTo(out, 1 shl 20) }
        } ?: error("无法读取文件")

        try {
            if (tmp.length() > MAX_FONT_BYTES && !isZip(tmp)) {
                error("文件过大，字体应小于 48 MB")
            }
            val added = ArrayList<Item>()
            if (isZip(tmp)) {
                ZipFile(tmp).use { zip ->
                    zip.entries().asSequence()
                        .filter { !it.isDirectory && isFont(it.name) && it.size in MIN_BYTES..MAX_FONT_BYTES }
                        .take(24)
                        .forEach { entry ->
                            val out = File(target, sanitize(File(entry.name).name))
                            zip.getInputStream(entry).use { input ->
                                out.outputStream().use { o -> input.copyTo(o, 1 shl 20) }
                            }
                            if (valid(out)) added += Item(out, displayName(out), out.length()) else out.delete()
                        }
                }
                if (added.isEmpty()) error("压缩包里没有可用的字体文件")
            } else {
                if (!isFontFile(tmp)) error("这不是字体文件，也不是装着字体的 zip")
                val safeName = if (isFont(shownName)) shownName else "imported-${System.currentTimeMillis()}.ttf"
                val out = File(target, sanitize(safeName))
                tmp.copyTo(out, overwrite = true)
                if (!valid(out)) {
                    out.delete()
                    error("这个文件不是有效的字体")
                }
                added += Item(out, displayName(out), out.length())
            }
            added
        } finally {
            tmp.delete()
        }
    }

    fun delete(context: Context, file: File): Boolean = runCatching {
        if (file.parentFile?.absolutePath == dir(context).absolutePath) file.delete() else false
    }.getOrDefault(false)

    fun exists(path: String?): Boolean = !path.isNullOrBlank() && File(path).let { it.isFile && it.length() > MIN_BYTES }

    // ---- 文件头判断 ----

    private fun head(file: File, count: Int = 4): ByteArray = runCatching {
        file.inputStream().use { input ->
            val buf = ByteArray(count)
            val n = input.read(buf)
            if (n <= 0) ByteArray(0) else buf.copyOf(n)
        }
    }.getOrDefault(ByteArray(0))

    private fun isZip(file: File): Boolean {
        val h = head(file)
        return h.size >= 4 && h[0] == 'P'.code.toByte() && h[1] == 'K'.code.toByte()
    }

    /** TrueType / OpenType / TrueType Collection 的魔数 */
    private fun isFontFile(file: File): Boolean {
        val h = head(file)
        if (h.size < 4) return false
        fun tag(a: Char, b: Char, c: Char, d: Char) =
            h[0] == a.code.toByte() && h[1] == b.code.toByte() &&
                h[2] == c.code.toByte() && h[3] == d.code.toByte()
        return tag('t', 'r', 'u', 'e') || tag('O', 'T', 'T', 'O') ||
            tag('t', 't', 'c', 'f') || (h[0].toInt() == 0 && h[1].toInt() == 1)
    }

    private fun sanitize(name: String): String {
        val clean = name.replace(Regex("[^A-Za-z0-9._\\u4e00-\\u9fa5-]"), "_")
        return if (clean.length > 96) clean.take(90) + clean.takeLast(6) else clean
    }

    private fun queryName(context: Context, uri: Uri): String? = runCatching {
        if (uri.scheme == "file") return@runCatching File(uri.path ?: "").name
        context.contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
        }
    }.getOrNull()
}
