package com.suibian.sunfile.data

import java.util.Locale

/** 小型内置术语表；精确查询，不宣称具备自然语言翻译能力。 */
object OfflineTerms {
    data class Entry(val english: String, val chinese: String)
    private val entries = listOf(
        Entry("file", "文件"), Entry("folder", "文件夹"), Entry("directory", "目录"),
        Entry("path", "路径"), Entry("name", "名称"), Entry("size", "大小"),
        Entry("read", "读取"), Entry("write", "写入"), Entry("save", "保存"),
        Entry("delete", "删除"), Entry("rename", "重命名"), Entry("copy", "复制"),
        Entry("paste", "粘贴"), Entry("move", "移动"), Entry("search", "搜索"),
        Entry("replace", "替换"), Entry("preview", "预览"), Entry("cancel", "取消"),
        Entry("confirm", "确认"), Entry("error", "错误"), Entry("warning", "警告"),
        Entry("permission", "权限"), Entry("access denied", "访问被拒绝"),
        Entry("read only", "只读"), Entry("not found", "未找到"),
        Entry("backup", "备份"), Entry("restore", "恢复"), Entry("history", "历史记录"),
        Entry("version", "版本"), Entry("branch", "分支"), Entry("commit", "提交"),
        Entry("merge", "合并"), Entry("conflict", "冲突"), Entry("difference", "差异"),
        Entry("source", "源"), Entry("target", "目标"), Entry("encoding", "编码"),
        Entry("binary", "二进制"), Entry("text", "文本"), Entry("archive", "归档"),
        Entry("compress", "压缩"), Entry("extract", "解压"), Entry("download", "下载"),
        Entry("upload", "上传"), Entry("connection", "连接"), Entry("timeout", "超时"),
        Entry("cache", "缓存"), Entry("buffer", "缓冲区"), Entry("thread", "线程"),
        Entry("process", "进程"), Entry("function", "函数"), Entry("variable", "变量"),
        Entry("constant", "常量"), Entry("parameter", "参数"), Entry("return value", "返回值"),
        Entry("exception", "异常"), Entry("syntax tree", "语法树"), Entry("selection", "选区"),
        Entry("cursor", "光标"), Entry("regular expression", "正则表达式")
    )
    const val MAX_QUERY = 128
    fun lookup(text: String): List<Entry> {
        if (text.length > MAX_QUERY) return emptyList()
        val query = text.trim().lowercase(Locale.ROOT).replace(Regex("[ _-]+"), " ")
        if (query.isEmpty()) return emptyList()
        return entries.filter { it.english == query || it.chinese == query }
    }
}
