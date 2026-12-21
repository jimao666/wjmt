package com.suibian.sunfile.data

import java.io.File

/** 列表中的一行（文件或目录） */
data class FileEntry(
    val file: File,
    val name: String,
    val isDir: Boolean,
    val size: Long,
    val lastModified: Long,
    /** inode 变更时间，作为「创建/变更」这一列的数据源；shell 枚举时为 0 */
    val created: Long = 0L,
    val isHidden: Boolean,
    val canRead: Boolean,
    val canWrite: Boolean,
    val childCount: Int = 0,
    /** 权限串（如 rw-r--r--），仅在通过 shell 枚举时可用 */
    val mode: String? = null,
    /** 是否为本应用产出的加密容器（列表里显示锁标） */
    val encrypted: Boolean = false,
    /**
     * 压缩包内条目的虚拟路径（`zip://…!/inner/`）。
     *
     * 不能靠 [file] 存这个值：`File("zip://a.zip!/x")` 会被 Android 的文件名规范化
     * 吃掉结尾斜杠、合并双斜杠，目录于是变成文件路径，进入后列表为空。
     * 所以虚拟路径单独存原样字符串，[file] 只作为可展示的占位。
     */
    val virtualPath: String? = null
) {
    /** 真实的定位路径：包内条目取虚拟路径原文，其余取文件系统绝对路径。 */
    val path: String get() = virtualPath ?: file.absolutePath
}

enum class SortMode(val label: String) {
    NAME("名称"),
    SIZE("大小"),
    DATE("时间"),
    TYPE("类型")
}

data class SortSpec(val mode: SortMode = SortMode.NAME, val ascending: Boolean = true) {
    fun nextFor(mode: SortMode): SortSpec =
        if (this.mode == mode) SortSpec(mode, !ascending) else SortSpec(mode, true)
}

/** 剪贴板：待复制/移动的路径集合 */
data class ClipItem(val paths: List<String>, val cut: Boolean) {
    val isEmpty: Boolean get() = paths.isEmpty()
}
