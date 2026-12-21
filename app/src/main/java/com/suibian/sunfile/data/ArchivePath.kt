package com.suibian.sunfile.data

import java.io.File

/**
 * 压缩包内条目的「真实路径」规则。
 *
 * 以前压缩包内条目用 `zip://…!/inner/` 这种虚拟 URI，问题是一旦它离开
 * 当前栏（复制、粘贴、写进剪贴板、当参数传给别的功能）就没人认得了，
 * 界面里也会冒出 `zip://` 这种奇怪的字样。
 *
 * 现在改成：**压缩包内条目的路径 = 压缩包文件路径 + 包内相对路径**，
 * 也就是 `GuiMusic_Web.zip` 里的 `assets/css` 记为
 * `/storage/emulated/0/GuiMusic_Web.zip/assets/css`。
 *
 * 这是一个合法的本地路径格式，任何地方都能当字符串用；而「它是不是包内条目」
 * 由所在栏是否正处于压缩包（[com.suibian.sunfile.vm.PaneState.archive]）决定，
 * 不再依赖路径里藏标记。
 */
object ArchivePath {

    /**
     * 把压缩包内的条目拼成真实路径。
     *
     * @param archive 压缩包文件
     * @param inner 包内相对路径（可带首尾斜杠，空表示包根目录）
     */
    fun entryPath(archive: File, inner: String): String {
        val clean = inner.replace('\\', '/').trim('/')
        val base = archive.absolutePath
        return if (clean.isEmpty()) base else "$base/$clean"
    }

    /**
     * 从真实路径里取出包内相对路径。
     *
     * @param archive 压缩包文件
     * @param path 形如 `/…/a.zip/inner/dir` 的路径
     * @return 包内相对路径（不带首尾斜杠，空表示包根）；路径不在这个包下面时返回 null
     */
    fun insideOf(archive: File, path: String): String? {
        val base = archive.absolutePath.replace('\\', '/').trimEnd('/')
        val target = path.replace('\\', '/').trimEnd('/')
        if (target == base) return ""
        val prefix = "$base/"
        if (!target.startsWith(prefix)) return null
        return target.removePrefix(prefix).trim('/')
    }

    /** 包内路径的父级（用于「上一级」）。 */
    fun parentOf(inner: String): String {
        val clean = inner.trim('/')
        val index = clean.lastIndexOf('/')
        return if (index <= 0) "" else clean.substring(0, index)
    }

    /** 拼接包内子路径。 */
    fun childOf(inner: String, name: String): String {
        val clean = inner.trim('/')
        return if (clean.isEmpty()) name.trim('/') else "$clean/${name.trim('/')}"
    }

    /** 压缩包是否支持写入（只有未加密的 ZIP 才可写）。 */
    fun isWritable(archive: File): Boolean =
        Archives.kindOf(archive) == Archives.Kind.ZIP && ZipArchive.meta(archive).writable
}
