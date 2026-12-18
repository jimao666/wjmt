package com.suibian.sunfile.ui.editor

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import com.suibian.sunfile.ui.theme.SunPalette

/** 语法高亮配色，随主题切换 */
data class CodeColors(
    val keyword: Color,
    val string: Color,
    val comment: Color,
    val number: Color,
    val annotation: Color,
    val tag: Color,
    val function: Color = keyword,
    val type: Color = tag,
    val property: Color = annotation,
    val literal: Color = number,
    val operator: Color = comment,
    val punctuation: Color = comment,
    val variable: Color = string,
    val heading: Color = keyword,
    val link: Color = annotation
) {
    companion object {
        fun of(p: SunPalette) = CodeColors(
            keyword = p.CodeKeyword,
            string = p.CodeString,
            comment = p.CodeComment,
            number = p.CodeNumber,
            annotation = p.CodeAnnotation,
            tag = p.CodeTag,
            function = p.CodeKeyword,
            type = p.CodeTag,
            property = p.CodeAnnotation,
            literal = p.CodeNumber,
            operator = p.TextSecondary,
            punctuation = p.TextTertiary,
            variable = p.CodeString,
            heading = p.CodeKeyword,
            link = p.FileName
        )
    }
}

/** 语法高亮使用的语言 */
enum class Lang(val label: String) {
    PLAIN("纯文本"),
    KOTLIN("Kotlin"),
    JAVA("Java"),
    JAVASCRIPT("JavaScript"),
    TYPESCRIPT("TypeScript"),
    PYTHON("Python"),
    SHELL("Shell"),
    C("C"),
    CPP("C++"),
    CSHARP("C#"),
    GO("Go"),
    RUST("Rust"),
    PHP("PHP"),
    RUBY("Ruby"),
    SWIFT("Swift"),
    JSON("JSON"),
    XML("XML"),
    HTML("HTML"),
    CSS("CSS"),
    SQL("SQL"),
    YAML("YAML"),
    PROPERTIES("Properties"),
    MARKDOWN("Markdown"),
    SMALI("Smali"),
    GRADLE("Gradle"),
    LUA("Lua"),
    DART("Dart"),
    DOCKER("Dockerfile"),
    INI("INI")
}

object Syntax {

    val DarkCode = CodeColors(
        keyword = Color(0xFF82B8FF),
        string = Color(0xFF5FE3B0),
        comment = Color(0xFF66788F),
        number = Color(0xFFFFC24D),
        annotation = Color(0xFF4FD8FF),
        tag = Color(0xFF9FB4FF)
    )

    /** 语法高亮不因文件大小关闭；编辑器会通过增量转换与分页控制重排成本。 */

    // 内置语法着色已移除：文本着色统一由 MT 语法（见 SyntaxPlugins.kt）完成。

    // ---------------- 兼容旧接口 ----------------

    fun snippetsFor(lang: Lang): List<SnippetDef> = CompletionEngine.snippetsFor(lang)

    // ---------------- 智能编辑 ----------------

    fun smartEdit(new: TextFieldValue, old: TextFieldValue): TextFieldValue {
        if (new.composition != null) return new
        if (new.text.length == old.text.length + 1 && new.selection.collapsed) {
            val caret = new.selection.start
            if (caret <= 0 || caret > new.text.length) return new
            val inserted = new.text[caret - 1]
            if (inserted == '\n') {
                val before = new.text.substring(0, caret - 1)
                val lineStart = before.lastIndexOf('\n') + 1
                val prevLine = before.substring(lineStart)
                var indent = prevLine.takeWhile { it == ' ' || it == '\t' }
                val trimmed = prevLine.trimEnd()
                if (trimmed.endsWith("{") || trimmed.endsWith(":") || trimmed.endsWith("(") ||
                    trimmed.endsWith("[") || trimmed.endsWith("->") || trimmed.endsWith("=>")
                ) indent += "    "
                if (indent.isNotEmpty()) {
                    val text = new.text.substring(0, caret) + indent + new.text.substring(caret)
                    return TextFieldValue(text, TextRange(caret + indent.length))
                }
                return new
            }
            if (inserted == '{' || inserted == '(' || inserted == '[' || inserted == '"' || inserted == '\'') {
                val close = when (inserted) {
                    '{' -> '}'
                    '(' -> ')'
                    '[' -> ']'
                    else -> inserted
                }
                if (caret < new.text.length && new.text[caret] == close) return new
                // 引号只在明显是代码位置时自动补：避免在单词中间打断输入
                if (inserted == '"' || inserted == '\'') {
                    val prev = new.text.getOrNull(caret - 2)
                    if (prev != null && (prev.isLetterOrDigit() || prev == '_')) return new
                }
                val text = new.text.substring(0, caret) + close + new.text.substring(caret)
                return TextFieldValue(text, TextRange(caret))
            }
        }
        return new
    }

    // ---------------- 插件语法 ----------------

    /**
     * 委托给同包 syntaxTokenTransformation；签名与返回类型不变。
     * 每次调用都会新建转换器，主题（CodeColors）变化时重新分词；分词在后台线程完成。
     */
    fun pluginTransformation(plugin: SyntaxPlugin, colors: CodeColors): VisualTransformation =
        syntaxTokenTransformation(plugin, colors)

    // ---------------- 格式化 ----------------

    fun formatJson(text: String): String? = runCatching {
        val value = org.json.JSONTokener(text).nextValue()
        when (value) {
            is org.json.JSONObject -> value.toString(2)
            is org.json.JSONArray -> value.toString(2)
            else -> null
        }
    }.getOrNull()

    fun formatXml(text: String): String? = runCatching {
        val compact = text.replace(Regex(">\\s*<"), "><").trim()
        val sb = StringBuilder()
        var depth = 0
        val tokens = Regex("<[^>]+>|[^<]+").findAll(compact).map { it.value }.toList()
        tokens.forEach { token ->
            val t = token.trim()
            if (t.isEmpty()) return@forEach
            when {
                t.startsWith("</") -> {
                    depth = (depth - 1).coerceAtLeast(0)
                    sb.append("  ".repeat(depth)).append(t).append('\n')
                }
                t.startsWith("<?") || t.startsWith("<!") -> sb.append(t).append('\n')
                t.startsWith("<") && t.endsWith("/>") -> sb.append("  ".repeat(depth)).append(t).append('\n')
                t.startsWith("<") -> {
                    sb.append("  ".repeat(depth)).append(t).append('\n')
                    depth++
                }
                else -> sb.append("  ".repeat(depth)).append(t).append('\n')
            }
        }
        if (tokens.isEmpty()) null else sb.toString().trimEnd()
    }.getOrNull()

    /** 严格模式的错误定位：扫描括号与字符串，返回第一个不平衡的位置所在行。 */
    fun jsonErrorLine(text: String): Int? {
        var depth = 0
        var inString = false
        var escaped = false
        var line = 1
        var lastOpenLine = 0
        for (ch in text) {
            if (ch == '\n') line++
            if (inString) {
                when {
                    escaped -> escaped = false
                    ch == '\\' -> escaped = true
                    ch == '"' -> inString = false
                }
                continue
            }
            when (ch) {
                '"' -> inString = true
                '{', '[' -> { depth++; lastOpenLine = line }
                '}', ']' -> {
                    depth--
                    if (depth < 0) return line
                }
            }
        }
        return when {
            inString -> line
            depth > 0 -> lastOpenLine.coerceAtLeast(1)
            else -> null
        }
    }
}
