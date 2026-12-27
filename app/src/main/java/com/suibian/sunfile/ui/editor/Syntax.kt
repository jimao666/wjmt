package com.suibian.sunfile.ui.editor

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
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
        fun of(p: SunPalette): CodeColors {
            // 浅色主题正文偏暗，深色主题正文偏亮
            val isDark = p.TextPrimary.luminance() > 0.5f
            return if (isDark) mtDarkColors() else mtLightColors()
        }

        private fun mtLightColors() = CodeColors(
            keyword = Color(0xFF0033B3),
            string = Color(0xFF067D17),
            comment = Color(0xFF8C8C8C),
            number = Color(0xFF1750EB),
            annotation = Color(0xFF9E880D),
            tag = Color(0xFFC41A16),
            function = Color(0xFF00627A),
            type = Color(0xFFC41A16),
            property = Color(0xFF871094),
            literal = Color(0xFF1750EB),
            operator = Color(0xFF8C8C8C),
            punctuation = Color(0xFF8C8C8C),
            variable = Color(0xFF871094),
            heading = Color(0xFF0033B3),
            link = Color(0xFF00627A)
        )

        private fun mtDarkColors() = CodeColors(
            keyword = Color(0xFFCC7832),
            string = Color(0xFF6A8759),
            comment = Color(0xFF808080),
            number = Color(0xFF6897BB),
            annotation = Color(0xFFBBB529),
            tag = Color(0xFF9876AA),
            function = Color(0xFFFFC66D),
            type = Color(0xFFA9B7C6),
            property = Color(0xFF9876AA),
            literal = Color(0xFF6897BB),
            operator = Color(0xFFA9B7C6),
            punctuation = Color(0xFFA9B7C6),
            variable = Color(0xFF9876AA),
            heading = Color(0xFFCC7832),
            link = Color(0xFF287BDE)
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
        keyword = Color(0xFFCC7832),
        string = Color(0xFF6A8759),
        comment = Color(0xFF808080),
        number = Color(0xFF6897BB),
        annotation = Color(0xFFBBB529),
        tag = Color(0xFF9876AA),
        function = Color(0xFFFFC66D),
        type = Color(0xFFA9B7C6),
        property = Color(0xFF9876AA),
        literal = Color(0xFF6897BB),
        operator = Color(0xFFA9B7C6),
        punctuation = Color(0xFFA9B7C6),
        variable = Color(0xFF9876AA),
        heading = Color(0xFFCC7832),
        link = Color(0xFF287BDE)
    )

    /** 语法高亮不因文件大小关闭；编辑器会通过增量转换与分页控制重排成本。 */

    // 内置语法着色已移除：文本着色统一由 MT 语法（见 SyntaxPlugins.kt）完成。

    // ---------------- 语言识别 ----------------

    /** 根据手动选择的 MT 语法插件推断语言类型，供补全/自动缩进使用。 */
    fun langForPlugin(plugin: SyntaxPlugin?): Lang? {
        if (plugin == null) return null
        val name = plugin.name.trim().lowercase()
        val id = plugin.id.trim().lowercase()
        Lang.values().firstOrNull { it != Lang.PLAIN && it.label.lowercase() == name }?.let { return it }
        Lang.values().firstOrNull { it != Lang.PLAIN && it.name.lowercase() == id }?.let { return it }
        val keys = listOf(
            "typescript" to Lang.TYPESCRIPT, "javascript" to Lang.JAVASCRIPT,
            "kotlin" to Lang.KOTLIN, "java" to Lang.JAVA,
            "python" to Lang.PYTHON, "csharp" to Lang.CSHARP, "c++" to Lang.CPP,
            "cpp" to Lang.CPP, "rust" to Lang.RUST, "golang" to Lang.GO, "go" to Lang.GO,
            "php" to Lang.PHP, "ruby" to Lang.RUBY, "swift" to Lang.SWIFT,
            "json" to Lang.JSON, "xml" to Lang.XML, "html" to Lang.HTML,
            "css" to Lang.CSS, "sql" to Lang.SQL, "yaml" to Lang.YAML,
            "properties" to Lang.PROPERTIES, "markdown" to Lang.MARKDOWN,
            "smali" to Lang.SMALI, "gradle" to Lang.GRADLE, "lua" to Lang.LUA,
            "dart" to Lang.DART, "dockerfile" to Lang.DOCKER, "shell" to Lang.SHELL,
            "bash" to Lang.SHELL, "ini" to Lang.INI
        )
        val all = "$name $id"
        for ((key, lang) in keys) if (all.contains(key)) return lang
        if (id == "c" || name == "c") return Lang.C
        for (ext in plugin.extensions) {
            val detected = langFor("file.$ext")
            if (detected != Lang.PLAIN) return detected
        }
        return null
    }

    /** 按文件名后缀判断语言：只用于编辑器状态、补全与格式化入口，不再驱动任何自带着色。 */
    fun langFor(fileName: String): Lang {
        val name = fileName.lowercase()
        val ext = name.substringAfterLast('.', "")
        return when {
            name == "dockerfile" || name.startsWith("dockerfile.") -> Lang.DOCKER
            name == "makefile" || name == "cmakelists.txt" -> Lang.SHELL
            name == "gradle.properties" -> Lang.PROPERTIES
            ext == "kt" || ext == "kts" -> Lang.KOTLIN
            ext == "java" -> Lang.JAVA
            ext == "js" || ext == "mjs" || ext == "cjs" || ext == "jsx" || ext == "vue" || ext == "svelte" -> Lang.JAVASCRIPT
            ext == "ts" || ext == "tsx" || ext == "mts" || ext == "cts" -> Lang.TYPESCRIPT
            ext == "py" || ext == "pyw" -> Lang.PYTHON
            ext == "sh" || ext == "bash" || ext == "zsh" || ext == "bat" || ext == "cmd" ||
                ext == "ps1" || ext == "fish" -> Lang.SHELL
            ext == "c" || ext == "h" -> Lang.C
            ext == "cpp" || ext == "cc" || ext == "cxx" || ext == "hpp" || ext == "hh" ||
                ext == "hxx" -> Lang.CPP
            ext == "cs" -> Lang.CSHARP
            ext == "go" -> Lang.GO
            ext == "rs" -> Lang.RUST
            ext == "php" -> Lang.PHP
            ext == "rb" -> Lang.RUBY
            ext == "swift" -> Lang.SWIFT
            ext == "json" || ext == "json5" || ext == "jsonc" -> Lang.JSON
            ext == "xml" || ext == "plist" || ext == "svg" || ext == "xhtml" -> Lang.XML
            ext == "html" || ext == "htm" -> Lang.HTML
            ext == "css" || ext == "scss" || ext == "less" -> Lang.CSS
            ext == "sql" -> Lang.SQL
            ext == "yml" || ext == "yaml" -> Lang.YAML
            ext == "properties" || ext == "conf" || ext == "cfg" || ext == "env" -> Lang.PROPERTIES
            ext == "ini" || ext == "toml" -> Lang.INI
            ext == "md" || ext == "markdown" || ext == "mdx" -> Lang.MARKDOWN
            ext == "gradle" || ext == "groovy" -> Lang.GRADLE
            ext == "lua" -> Lang.LUA
            ext == "dart" -> Lang.DART
            ext == "asm" || ext == "s" || ext == "inc" -> Lang.C
            ext == "proto" || ext == "thrift" || ext == "m" || ext == "mm" -> Lang.CPP
            ext == "r" || ext == "pl" || ext == "pm" || ext == "tcl" -> Lang.PYTHON
            ext == "awk" || ext == "sed" || ext == "bashrc" || ext == "zshrc" -> Lang.SHELL
            ext == "ktm" || ext == "ktm2" -> Lang.KOTLIN
            ext == "lock" || ext == "sum" || ext == "gitignore" || ext == "editorconfig" -> Lang.PLAIN
            else -> Lang.PLAIN
        }
    }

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
