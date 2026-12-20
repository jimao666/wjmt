package com.suibian.sunfile.data

import java.io.File

/**
 * 压缩包虚拟路径工具。
 *
 * 双面板里压缩包内的条目复用普通列表：路径统一写成
 * `zip://<压缩包绝对路径>!/<包内相对路径>`，以斜杠结尾的表示目录。
 * 这里集中处理「本地路径 / 压缩包内路径」的判断与解析，避免各处重复拆字符串。
 */
object ArchivePath {
    const val SCHEME = "zip://"
    const val SEPARATOR = "!/"

    /** 解析结果：压缩包文件 + 包内前缀（目录不带首尾斜杠）+ 原始路径是否以斜杠结尾。 */
    data class Parsed(val archive: File, val prefix: String, val trailingSlash: Boolean)

    fun isArchivePath(path: String): Boolean = path.startsWith(SCHEME)

    fun isLocal(path: String): Boolean = !isArchivePath(path)

    /** 解析成压缩包文件与包内前缀（目录前缀不带首尾斜杠）。 */
    fun parse(path: String): Parsed? {
        if (!isArchivePath(path)) return null
        val encoded = path.removePrefix(SCHEME)
        val separator = encoded.indexOf(SEPARATOR)
        val filePart = if (separator >= 0) encoded.substring(0, separator) else encoded
        if (filePart.isEmpty()) return null
        val inner = if (separator >= 0) encoded.substring(separator + SEPARATOR.length) else ""
        return Parsed(
            archive = File(filePart),
            prefix = inner.replace('\\', '/').trim('/'),
            trailingSlash = inner.endsWith("/")
        )
    }

    /** 从路径里取压缩包文件；不是压缩包路径时返回 null。 */
    fun archiveFileOf(path: String): File? = parse(path)?.archive

    /** 从路径里取包内条目名（目录不带结尾斜杠）。 */
    fun entryNameOf(path: String): String? = parse(path)?.prefix

    /** 从压缩包文件与包内条目名拼出虚拟路径。 */
    fun build(archive: File, entryName: String = "", directory: Boolean = false): String {
        val clean = entryName.replace('\\', '/').trim('/')
        val tail = when {
            clean.isEmpty() -> ""
            directory -> "$clean/"
            else -> clean
        }
        return "$SCHEME${archive.absolutePath}$SEPARATOR$tail"
    }

    fun parentPrefix(prefix: String): String {
        val clean = prefix.trim('/')
        val index = clean.lastIndexOf('/')
        return if (index <= 0) "" else clean.substring(0, index)
    }

    fun childPrefix(prefix: String, child: String): String {
        val clean = prefix.trim('/')
        return if (clean.isEmpty()) child else "$clean/$child"
    }

    /** 压缩包是否支持写入（只有未加密的 ZIP 才可写）。 */
    fun isWritable(archive: File): Boolean =
        Archives.kindOf(archive) == Archives.Kind.ZIP && ZipArchive.meta(archive).writable

    /** 压缩包所在本地目录；虚拟路径落到包所在的真实目录。 */
    fun localDirOf(path: String): File? =
        parse(path)?.archive?.parentFile ?: if (!isArchivePath(path)) File(path) else null
}
