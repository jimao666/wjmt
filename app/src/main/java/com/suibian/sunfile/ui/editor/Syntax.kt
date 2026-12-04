package com.suibian.sunfile.ui.editor

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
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

/**
 * 一种语言的词法配置。
 *
 * 这里的模型对着 Treesitter 的思路做减法：不做完整语法树，但保留
 * 「同一份文本只扫一遍」「字符串 / 注释可以跨行」「关键字、类型、字面量、
 * 函数调用、属性访问分开着色」这几件真正影响可读性的事。
 */
internal data class Dialect(
    val keywords: Set<String> = emptySet(),
    val types: Set<String> = emptySet(),
    val literals: Set<String> = emptySet(),
    val lineComments: List<String> = emptyList(),
    val blockComments: List<Pair<String, String>> = emptyList(),
    val quotes: String = "\"'",
    val tripleQuotes: Boolean = false,
    val annotation: Boolean = false,
    val hashPreprocessor: Boolean = false,
    val xml: Boolean = false,
    val css: Boolean = false,
    val json: Boolean = false,
    val sql: Boolean = false,
    val yaml: Boolean = false,
    val shell: Boolean = false,
    val markdown: Boolean = false,
    val caseInsensitive: Boolean = false
)

object Syntax {

    val DarkCode = CodeColors(
        keyword = Color(0xFF82B8FF),
        string = Color(0xFF5FE3B0),
        comment = Color(0xFF66788F),
        number = Color(0xFFFFC24D),
        annotation = Color(0xFF4FD8FF),
        tag = Color(0xFF9FB4FF)
    )

    /** 超过这个长度就不再上色：整段重排已经很重，颜色是第二优先级 */
    private const val HIGHLIGHT_LIMIT = 160_000

    // ---------------- 词表 ----------------

    private val kotlin = setOf(
        "package", "import", "class", "interface", "object", "fun", "val", "var", "vararg", "typealias",
        "if", "else", "when", "for", "while", "do", "return", "break", "continue", "throw", "try", "catch",
        "finally", "is", "as", "in", "out", "by", "where", "init", "constructor", "this", "super", "null",
        "true", "false", "abstract", "open", "final", "override", "private", "public", "protected",
        "internal", "data", "sealed", "enum", "companion", "inline", "suspend", "lateinit", "const",
        "crossinline", "noinline", "reified", "operator", "infix", "tailrec", "external", "annotation",
        "get", "set", "field", "it", "until", "downTo", "step", "async", "await", "actual", "expect"
    )
    private val kotlinTypes = setOf(
        "Int", "Long", "Float", "Double", "Boolean", "Char", "String", "Any", "Unit", "Nothing",
        "List", "MutableList", "Set", "MutableSet", "Map", "MutableMap", "Array", "IntArray",
        "Byte", "Short", "Number", "Comparable", "Iterable", "Sequence", "Pair", "Triple", "Result"
    )
    private val java = setOf(
        "abstract", "assert", "boolean", "break", "byte", "case", "catch", "char", "class", "const",
        "continue", "default", "do", "double", "else", "enum", "extends", "final", "finally", "float",
        "for", "goto", "if", "implements", "import", "instanceof", "int", "interface", "long", "native",
        "new", "package", "private", "protected", "public", "return", "short", "static", "strictfp",
        "super", "switch", "synchronized", "this", "throw", "throws", "transient", "try", "void",
        "volatile", "while", "true", "false", "null", "var", "record", "sealed", "permits", "yield"
    )
    private val js = setOf(
        "break", "case", "catch", "class", "const", "continue", "debugger", "default", "delete", "do",
        "else", "export", "extends", "finally", "for", "function", "if", "import", "in", "instanceof",
        "let", "new", "return", "super", "switch", "this", "throw", "try", "typeof", "var", "void",
        "while", "with", "yield", "async", "await", "true", "false", "null", "undefined", "interface",
        "type", "enum", "implements", "readonly", "public", "private", "protected", "static", "of",
        "get", "set", "declare", "namespace", "abstract", "as", "satisfies"
    )
    private val python = setOf(
        "and", "as", "assert", "async", "await", "break", "class", "continue", "def", "del", "elif",
        "else", "except", "finally", "for", "from", "global", "if", "import", "in", "is", "lambda",
        "nonlocal", "not", "or", "pass", "raise", "return", "try", "while", "with", "yield", "True",
        "False", "None", "self", "match", "case", "type"
    )
    private val shell = setOf(
        "if", "then", "else", "elif", "fi", "for", "while", "until", "do", "done", "case", "esac",
        "function", "in", "select", "time", "return", "exit", "break", "continue", "local", "export",
        "readonly", "declare", "unset", "shift", "source", "alias", "trap", "set", "eval", "exec"
    )
    private val cLike = setOf(
        "auto", "break", "case", "char", "const", "continue", "default", "do", "double", "else",
        "enum", "extern", "float", "for", "goto", "if", "inline", "int", "long", "register", "restrict",
        "return", "short", "signed", "sizeof", "static", "struct", "switch", "typedef", "union",
        "unsigned", "void", "volatile", "while", "class", "namespace", "template", "typename", "public",
        "private", "protected", "virtual", "override", "new", "delete", "try", "catch", "throw",
        "using", "constexpr", "nullptr", "true", "false", "include", "define", "ifdef", "ifndef", "endif",
        "noexcept", "concept", "requires", "co_await", "co_return", "co_yield"
    )
    private val csharp = cLike + setOf(
        "string", "bool", "decimal", "var", "foreach", "in", "is", "as", "async", "await", "partial",
        "readonly", "sealed", "params", "base", "this", "get", "set", "value", "record", "init", "with"
    )
    private val go = setOf(
        "break", "case", "chan", "const", "continue", "default", "defer", "else", "fallthrough", "for",
        "func", "go", "goto", "if", "import", "interface", "map", "package", "range", "return", "select",
        "struct", "switch", "type", "var", "nil", "true", "false", "make", "new", "len", "cap", "append"
    )
    private val rust = setOf(
        "as", "break", "const", "continue", "crate", "else", "enum", "extern", "false", "fn", "for",
        "if", "impl", "in", "let", "loop", "match", "mod", "move", "mut", "pub", "ref", "return",
        "self", "Self", "static", "struct", "super", "trait", "true", "type", "unsafe", "use", "where",
        "while", "async", "await", "dyn", "Some", "None", "Ok", "Err"
    )
    private val php = setOf(
        "abstract", "and", "array", "as", "break", "callable", "case", "catch", "class", "clone", "const",
        "continue", "declare", "default", "do", "echo", "else", "elseif", "empty", "enddeclare", "endfor",
        "endforeach", "endif", "endswitch", "endwhile", "extends", "final", "finally", "fn", "for",
        "foreach", "function", "global", "goto", "if", "implements", "include", "instanceof", "insteadof",
        "interface", "isset", "list", "match", "namespace", "new", "or", "print", "private", "protected",
        "public", "readonly", "require", "return", "static", "switch", "throw", "trait", "try", "unset",
        "use", "var", "while", "xor", "yield", "true", "false", "null"
    )
    private val ruby = setOf(
        "BEGIN", "END", "alias", "and", "begin", "break", "case", "class", "def", "defined?", "do",
        "else", "elsif", "end", "ensure", "false", "for", "if", "in", "module", "next", "nil", "not",
        "or", "redo", "rescue", "retry", "return", "self", "super", "then", "true", "undef", "unless",
        "until", "when", "while", "yield", "require", "attr_accessor", "puts"
    )
    private val swift = setOf(
        "associatedtype", "class", "deinit", "enum", "extension", "fileprivate", "func", "import",
        "init", "inout", "internal", "let", "open", "operator", "private", "protocol", "public",
        "static", "struct", "subscript", "typealias", "var", "break", "case", "continue", "default",
        "defer", "do", "else", "fallthrough", "for", "guard", "if", "in", "repeat", "return", "switch",
        "where", "while", "as", "catch", "false", "is", "nil", "rethrows", "super", "self", "throw",
        "throws", "true", "try", "await", "async", "some", "any"
    )
    private val sql = setOf(
        "SELECT", "FROM", "WHERE", "INSERT", "INTO", "VALUES", "UPDATE", "SET", "DELETE", "CREATE",
        "TABLE", "ALTER", "DROP", "INDEX", "JOIN", "LEFT", "RIGHT", "INNER", "OUTER", "ON", "GROUP",
        "BY", "ORDER", "HAVING", "LIMIT", "OFFSET", "AS", "AND", "OR", "NOT", "NULL", "PRIMARY", "KEY",
        "FOREIGN", "REFERENCES", "UNIQUE", "DEFAULT", "DISTINCT", "COUNT", "SUM", "AVG", "MIN", "MAX",
        "CASE", "WHEN", "THEN", "ELSE", "END", "UNION", "ALL", "EXISTS", "LIKE", "IN", "BETWEEN",
        "BEGIN", "COMMIT", "ROLLBACK", "TRANSACTION", "PRAGMA", "WITH", "ASC", "DESC"
    )
    private val smali = setOf(
        ".class", ".super", ".source", ".field", ".method", ".end", ".annotation", ".param", ".line",
        ".local", ".registers", ".locals", ".prologue", ".catch", ".array-data", ".packed-switch",
        "invoke-virtual", "invoke-static", "invoke-direct", "invoke-super", "invoke-interface",
        "move-result", "move-result-wide", "move-object", "move", "const", "const-string", "const/4",
        "const/16", "const-wide", "new-instance", "new-array", "iget", "iput", "sget", "sput", "return",
        "return-void", "return-object", "if-eq", "if-ne", "if-lt", "if-ge", "if-eqz", "if-nez",
        "goto", "packed-switch", "check-cast", "instance-of", "throw", "monitor-enter", "monitor-exit"
    )
    private val lua = setOf(
        "and", "break", "do", "else", "elseif", "end", "false", "for", "function", "goto", "if", "in",
        "local", "nil", "not", "or", "repeat", "return", "then", "true", "until", "while", "require",
        "self", "pairs", "ipairs", "type", "tostring", "tonumber", "pcall", "error", "print"
    )
    private val dart = setOf(
        "abstract", "as", "assert", "async", "await", "break", "case", "catch", "class", "const",
        "continue", "default", "deferred", "do", "dynamic", "else", "enum", "export", "extends",
        "extension", "external", "factory", "false", "final", "finally", "for", "Function", "get",
        "hide", "if", "implements", "import", "in", "interface", "is", "late", "library", "mixin",
        "new", "null", "on", "operator", "part", "required", "rethrow", "return", "set", "show",
        "static", "super", "switch", "sync", "this", "throw", "true", "try", "typedef", "var", "void",
        "while", "with", "yield"
    )
    private val tomlKeys = setOf("true", "false", "inf", "nan")

    // ---------------- 语言识别 ----------------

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
            ext == "smali" -> Lang.SMALI
            ext == "gradle" || ext == "groovy" -> Lang.GRADLE
            ext == "lua" -> Lang.LUA
            ext == "dart" -> Lang.DART
            // 2.7.0：补齐常见工程/脚本后缀，让补全与高亮覆盖更多文件
            ext == "asm" || ext == "s" || ext == "inc" -> Lang.C
            ext == "proto" || ext == "thrift" || ext == "m" || ext == "mm" -> Lang.CPP
            ext == "r" || ext == "pl" || ext == "pm" || ext == "tcl" -> Lang.PYTHON
            ext == "awk" || ext == "sed" || ext == "bashrc" || ext == "zshrc" -> Lang.SHELL
            ext == "ktm" || ext == "ktm2" -> Lang.KOTLIN
            ext == "lock" || ext == "sum" || ext == "gitignore" || ext == "editorconfig" -> Lang.PLAIN
            else -> Lang.PLAIN
        }
    }

    private fun dialectOf(lang: Lang): Dialect = when (lang) {
        Lang.KOTLIN -> Dialect(kotlin, kotlinTypes, setOf("true", "false", "null"), listOf("//"), listOf("/*" to "*/"), annotation = true, tripleQuotes = true)
        Lang.GRADLE -> Dialect(kotlin, kotlinTypes, setOf("true", "false", "null"), listOf("//"), listOf("/*" to "*/"), annotation = true)
        Lang.JAVA -> Dialect(java, kotlinTypes, setOf("true", "false", "null"), listOf("//"), listOf("/*" to "*/"), annotation = true, tripleQuotes = true)
        Lang.JAVASCRIPT, Lang.TYPESCRIPT -> Dialect(js, kotlinTypes, setOf("true", "false", "null", "undefined", "NaN", "Infinity"), listOf("//"), listOf("/*" to "*/"), quotes = "\"'`", annotation = true)
        Lang.DART -> Dialect(dart, kotlinTypes, setOf("true", "false", "null"), listOf("//"), listOf("/*" to "*/"), quotes = "\"'", annotation = true)
        Lang.PYTHON -> Dialect(python, kotlinTypes, setOf("True", "False", "None"), listOf("#"), emptyList(), quotes = "\"'", tripleQuotes = true, annotation = true)
        Lang.SHELL, Lang.DOCKER -> Dialect(shell, emptySet(), setOf("true", "false"), listOf("#"), emptyList(), quotes = "\"'", shell = true)
        Lang.C, Lang.CPP -> Dialect(cLike, emptySet(), setOf("true", "false", "nullptr", "NULL"), listOf("//"), listOf("/*" to "*/"), hashPreprocessor = true)
        Lang.CSHARP -> Dialect(csharp, kotlinTypes, setOf("true", "false", "null"), listOf("//"), listOf("/*" to "*/"), annotation = true)
        Lang.GO -> Dialect(go, setOf("int", "int64", "float64", "string", "bool", "byte", "rune", "error"), setOf("true", "false", "nil"), listOf("//"), listOf("/*" to "*/"))
        Lang.RUST -> Dialect(rust, setOf("i32", "i64", "u32", "u64", "f32", "f64", "usize", "String", "str", "bool", "Vec", "Option", "Result"), setOf("true", "false", "None"), listOf("//"), listOf("/*" to "*/"), annotation = true)
        Lang.PHP -> Dialect(php, emptySet(), setOf("true", "false", "null"), listOf("//", "#"), listOf("/*" to "*/"))
        Lang.RUBY -> Dialect(ruby, emptySet(), setOf("true", "false", "nil"), listOf("#"), emptyList())
        Lang.SWIFT -> Dialect(swift, kotlinTypes, setOf("true", "false", "nil"), listOf("//"), listOf("/*" to "*/"), annotation = true)
        Lang.JSON -> Dialect(emptySet(), emptySet(), setOf("true", "false", "null"), emptyList(), emptyList(), json = true)
        Lang.XML, Lang.HTML -> Dialect(emptySet(), emptySet(), emptySet(), emptyList(), listOf("<!--" to "-->"), xml = true)
        Lang.CSS -> Dialect(emptySet(), emptySet(), emptySet(), emptyList(), listOf("/*" to "*/"), css = true)
        Lang.SQL -> Dialect(sql, emptySet(), setOf("NULL", "TRUE", "FALSE"), listOf("--", "#"), listOf("/*" to "*/"), sql = true)
        Lang.YAML -> Dialect(emptySet(), emptySet(), setOf("true", "false", "null", "yes", "no"), emptyList(), emptyList(), yaml = true)
        Lang.PROPERTIES -> Dialect(emptySet(), emptySet(), emptySet(), listOf("#", "!"), emptyList(), yaml = true)
        Lang.INI -> Dialect(tomlKeys, emptySet(), setOf("true", "false"), listOf("#", ";"), emptyList(), yaml = true)
        Lang.MARKDOWN -> Dialect(markdown = true, blockComments = listOf("<!--" to "-->"))
        Lang.SMALI -> Dialect(smali, emptySet(), setOf("true", "false", "null"), listOf("#"), emptyList(), annotation = true)
        Lang.LUA -> Dialect(lua, emptySet(), setOf("true", "false", "nil"), listOf("--"), listOf("--[[" to "]]"))
        Lang.PLAIN -> Dialect()
    }

    // ---------------- 主入口 ----------------

    fun highlight(text: String, lang: Lang, colors: CodeColors = DarkCode): AnnotatedString {
        if (lang == Lang.PLAIN || text.isEmpty()) return AnnotatedString(text)
        if (text.length > HIGHLIGHT_LIMIT) return AnnotatedString(text)
        val d = dialectOf(lang)
        return when {
            d.markdown -> highlightMarkdown(text, colors)
            d.xml -> highlightXml(text, colors)
            d.css -> highlightCss(text, colors)
            d.json -> highlightJson(text, colors)
            d.yaml -> highlightKeyValue(text, colors)
            else -> highlightCode(text, d, colors)
        }
    }

    private fun style(
        b: AnnotatedString.Builder,
        color: Color,
        start: Int,
        end: Int,
        italic: Boolean = false,
        bold: Boolean = false
    ) {
        if (end <= start) return
        b.addStyle(
            SpanStyle(
                color = color,
                fontStyle = if (italic) FontStyle.Italic else null,
                fontWeight = if (bold) FontWeight.Medium else null
            ),
            start,
            end
        )
    }

    // ---------------- 通用代码扫描 ----------------

    private fun highlightCode(text: String, d: Dialect, colors: CodeColors): AnnotatedString {
        val b = AnnotatedString.Builder(text)
        val n = text.length
        var i = 0
        var lineStart = 0

        fun identStart(c: Char) = c.isLetter() || c == '_' || c == '$'
        fun identPart(c: Char) = c.isLetterOrDigit() || c == '_' || c == '$'

        while (i < n) {
            val c = text[i]

            // 行首预处理指令
            if (d.hashPreprocessor && c == '#' && (i == 0 || text[i - 1] == '\n')) {
                val end = text.indexOf('\n', i).let { if (it < 0) n else it }
                style(b, colors.annotation, i, end)
                i = end
                continue
            }

            // 块注释（可跨行）
            var matched = false
            for ((open, close) in d.blockComments) {
                if (c == open[0] && text.startsWith(open, i)) {
                    val stop = text.indexOf(close, i + open.length)
                    val end = if (stop < 0) n else stop + close.length
                    style(b, colors.comment, i, end, italic = true)
                    i = end
                    matched = true
                    break
                }
            }
            if (matched) continue

            // 行注释
            for (lc in d.lineComments) {
                if (c == lc[0] && text.startsWith(lc, i)) {
                    // shell 的 # 只有出现在词首才算注释
                    if (d.shell && lc == "#" && i > 0 && !text[i - 1].isWhitespace() &&
                        text[i - 1] != ';' && text[i - 1] != '('
                    ) continue
                    val end = text.indexOf('\n', i).let { if (it < 0) n else it }
                    style(b, colors.comment, i, end, italic = true)
                    i = end
                    matched = true
                    break
                }
            }
            if (matched) continue

            // 字符串
            if (d.quotes.indexOf(c) >= 0) {
                val triple = d.tripleQuotes && i + 2 < n && text[i + 1] == c && text[i + 2] == c
                if (triple) {
                    val stop = text.indexOf("$c$c$c", i + 3)
                    val end = if (stop < 0) n else stop + 3
                    style(b, colors.string, i, end)
                    i = end
                    continue
                }
                var j = i + 1
                while (j < n) {
                    val ch = text[j]
                    if (ch == '\\') { j += 2; continue }
                    if (ch == c) { j++; break }
                    if (ch == '\n' && c != '`') break
                    j++
                }
                val end = j.coerceAtMost(n)
                style(b, colors.string, i, end)
                // 字符串里的 ${…} / $var 稍微提一下，读模板字符串时更清楚
                if (d.shell || d.quotes.contains('`')) {
                    var k = i + 1
                    while (k < end - 1) {
                        if (text[k] == '$' && k + 1 < end && (text[k + 1] == '{' || identStart(text[k + 1]))) {
                            var e = k + 1
                            if (text[e] == '{') {
                                val close = text.indexOf('}', e)
                                e = if (close in 0 until end) close + 1 else e
                            } else {
                                while (e < end && identPart(text[e])) e++
                            }
                            style(b, colors.variable, k, e.coerceAtMost(end))
                            k = e
                        } else k++
                    }
                }
                i = end
                continue
            }

            // 注解 / 装饰器
            if (d.annotation && c == '@' && i + 1 < n && identStart(text[i + 1])) {
                var j = i + 1
                while (j < n && (identPart(text[j]) || text[j] == '.')) j++
                style(b, colors.annotation, i, j)
                i = j
                continue
            }

            // 数字
            if (c.isDigit() || (c == '.' && i + 1 < n && text[i + 1].isDigit() && (i == 0 || !identPart(text[i - 1])))) {
                var j = i + 1
                while (j < n) {
                    val ch = text[j]
                    if (ch.isLetterOrDigit() || ch == '.' || ch == '_' || ch == '\'') j++ else break
                }
                style(b, colors.number, i, j)
                i = j
                continue
            }

            // 标识符
            if (identStart(c)) {
                var j = i + 1
                while (j < n && identPart(text[j])) j++
                val word = text.substring(i, j)
                val key = if (d.sql) word.uppercase() else word

                when {
                    key in d.keywords -> style(b, colors.keyword, i, j, bold = true)
                    word in d.types -> style(b, colors.type, i, j)
                    key in d.literals -> style(b, colors.literal, i, j)
                    else -> {
                        // 后面紧跟 '(' → 函数调用；前面是 '.' → 属性/成员
                        var k = j
                        while (k < n && (text[k] == ' ' || text[k] == '\t')) k++
                        val nextIsCall = k < n && text[k] == '('
                        var p = i - 1
                        while (p >= 0 && (text[p] == ' ' || text[p] == '\t')) p--
                        val isMember = p >= 0 && text[p] == '.'
                        when {
                            nextIsCall -> style(b, colors.function, i, j)
                            isMember -> style(b, colors.property, i, j)
                            word.length > 1 && word[0].isUpperCase() && word.drop(1).any { it.isLowerCase() } &&
                                text.getOrNull(j) != ':' -> style(b, colors.type, i, j)
                            d.shell && i > 0 && text[i - 1] == '$' -> style(b, colors.variable, i, j)
                        }
                    }
                }
                i = j
                continue
            }

            // 运算符与标点
            if (c in "=+-*/%<>!&|^~?:") {
                style(b, colors.operator, i, i + 1)
            } else if (c == '{' || c == '}' || c == '(' || c == ')' || c == '[' || c == ']' || c == ',' || c == ';') {
                style(b, colors.punctuation, i, i + 1)
            }
            if (c == '\n') lineStart = i + 1
            i++
        }
        return b.toAnnotatedString()
    }

    // ---------------- XML / HTML ----------------

    private fun highlightXml(text: String, colors: CodeColors): AnnotatedString {
        val b = AnnotatedString.Builder(text)
        val n = text.length
        var i = 0
        while (i < n) {
            if (text.startsWith("<!--", i)) {
                val stop = text.indexOf("-->", i + 4)
                val end = if (stop < 0) n else stop + 3
                style(b, colors.comment, i, end, italic = true)
                i = end; continue
            }
            if (text.startsWith("<![CDATA[", i)) {
                val stop = text.indexOf("]]>", i + 9)
                val end = if (stop < 0) n else stop + 3
                style(b, colors.string, i, end)
                i = end; continue
            }
            if (text[i] == '<') {
                var j = i + 1
                if (j < n && (text[j] == '/' || text[j] == '?' || text[j] == '!')) j++
                val nameStart = j
                while (j < n && (text[j].isLetterOrDigit() || text[j] == '-' || text[j] == ':' || text[j] == '_' || text[j] == '.')) j++
                if (j > nameStart) style(b, colors.tag, nameStart, j, bold = true)
                // 标签内部：属性名 + 属性值
                while (j < n && text[j] != '>') {
                    val ch = text[j]
                    if (ch == '"' || ch == '\'') {
                        val close = text.indexOf(ch, j + 1)
                        val end = if (close < 0) n else close + 1
                        style(b, colors.string, j, end)
                        j = end; continue
                    }
                    if (ch.isLetter() || ch == ':' || ch == '_') {
                        var k = j + 1
                        while (k < n && (text[k].isLetterOrDigit() || text[k] == '-' || text[k] == ':' || text[k] == '_')) k++
                        style(b, colors.property, j, k)
                        j = k; continue
                    }
                    j++
                }
                i = (j + 1).coerceAtMost(n)
                continue
            }
            // 实体
            if (text[i] == '&') {
                val semi = text.indexOf(';', i)
                if (semi in i + 1..i + 12) {
                    style(b, colors.annotation, i, semi + 1)
                    i = semi + 1
                    continue
                }
            }
            i++
        }
        return b.toAnnotatedString()
    }

    // ---------------- CSS ----------------

    private fun highlightCss(text: String, colors: CodeColors): AnnotatedString {
        val b = AnnotatedString.Builder(text)
        val n = text.length
        var i = 0
        var inBlock = false
        var afterColon = false
        while (i < n) {
            val c = text[i]
            if (text.startsWith("/*", i)) {
                val stop = text.indexOf("*/", i + 2)
                val end = if (stop < 0) n else stop + 2
                style(b, colors.comment, i, end, italic = true)
                i = end; continue
            }
            if (c == '{') {
                style(b, colors.punctuation, i, i + 1)
                inBlock = true; afterColon = false; i++; continue
            }
            if (c == '}') {
                style(b, colors.punctuation, i, i + 1)
                inBlock = false; afterColon = false; i++; continue
            }
            if (c == ':') {
                style(b, colors.operator, i, i + 1)
                afterColon = true; i++; continue
            }
            if (c == ';') {
                style(b, colors.punctuation, i, i + 1)
                afterColon = false; i++; continue
            }
            if (c == '"' || c == '\'') {
                val close = text.indexOf(c, i + 1)
                val end = if (close < 0) n else close + 1
                style(b, colors.string, i, end)
                i = end; continue
            }
            if (c == '@' && i + 1 < n && text[i + 1].isLetter()) {
                var j = i + 1
                while (j < n && (text[j].isLetterOrDigit() || text[j] == '-')) j++
                style(b, colors.keyword, i, j, bold = true)
                i = j; continue
            }
            if (c == '#' && i + 1 < n && (text[i + 1].isLetterOrDigit())) {
                var j = i + 1
                while (j < n && text[j].isLetterOrDigit()) j++
                style(b, colors.number, i, j)
                i = j; continue
            }
            if (c.isLetter() || c == '-' || c == '_' || c == '.') {
                var j = i + 1
                while (j < n && (text[j].isLetterOrDigit() || text[j] == '-' || text[j] == '_' || text[j] == '.')) j++
                val word = text.substring(i, j)
                when {
                    !inBlock -> style(b, colors.tag, i, j)
                    afterColon -> style(b, colors.string, i, j)
                    else -> style(b, colors.property, i, j)
                }
                i = j; continue
            }
            i++
        }
        return b.toAnnotatedString()
    }

    // ---------------- JSON ----------------

    private fun highlightJson(text: String, colors: CodeColors): AnnotatedString {
        val b = AnnotatedString.Builder(text)
        val n = text.length
        var i = 0
        while (i < n) {
            val c = text[i]
            if (c == '/' && i + 1 < n && (text[i + 1] == '/' || text[i + 1] == '*')) {
                val end = if (text[i + 1] == '/') {
                    text.indexOf('\n', i).let { if (it < 0) n else it }
                } else {
                    text.indexOf("*/", i + 2).let { if (it < 0) n else it + 2 }
                }
                style(b, colors.comment, i, end, italic = true)
                i = end
                continue
            }
            if (c == '"') {
                var j = i + 1
                while (j < n) {
                    if (text[j] == '\\') { j += 2; continue }
                    if (text[j] == '"') { j++; break }
                    j++
                }
                val end = j.coerceAtMost(n)
                // 跟着冒号的字符串是键
                var k = end
                while (k < n && text[k].isWhitespace()) k++
                val isKey = k < n && text[k] == ':'
                style(b, if (isKey) colors.property else colors.string, i, end)
                i = end
                continue
            }
            if (c.isDigit() || (c == '-' && i + 1 < n && text[i + 1].isDigit())) {
                var j = i + 1
                while (j < n && (text[j].isDigit() || text[j] == '.' || text[j] == 'e' ||
                    text[j] == 'E' || text[j] == '+' || text[j] == '-')
                ) j++
                style(b, colors.number, i, j)
                i = j
                continue
            }
            if (c.isLetter()) {
                var j = i + 1
                while (j < n && text[j].isLetter()) j++
                val w = text.substring(i, j)
                if (w == "true" || w == "false" || w == "null") style(b, colors.literal, i, j, bold = true)
                i = j
                continue
            }
            i++
        }
        return b.toAnnotatedString()
    }

    // ---------------- YAML / INI / properties ----------------

    private fun highlightKeyValue(text: String, colors: CodeColors): AnnotatedString {
        val b = AnnotatedString.Builder(text)
        val n = text.length
        var lineStart = 0
        while (lineStart <= n) {
            val lineEnd = text.indexOf('\n', lineStart).let { if (it < 0) n else it }
            val line = text.substring(lineStart, lineEnd)
            val trimmed = line.trimStart()
            if (trimmed.startsWith("#") || trimmed.startsWith(";") || trimmed.startsWith("!")) {
                style(b, colors.comment, lineStart, lineEnd, italic = true)
            } else {
                val sep = line.indexOfFirst { it == ':' || it == '=' }
                if (sep >= 0 && line.substring(0, sep).isNotBlank()) {
                    val keyStart = lineStart + (line.length - trimmed.length)
                    style(b, colors.property, keyStart, lineStart + sep)
                    style(b, colors.operator, lineStart + sep, lineStart + sep + 1)
                    val valueStart = lineStart + sep + 1
                    if (valueStart < lineEnd) {
                        val v = text.substring(valueStart, lineEnd).trimStart()
                        val vo = lineEnd - v.length
                        style(b, if (v.startsWith("\"") || v.startsWith("'")) colors.string else colors.literal, vo, lineEnd)
                    }
                } else if (trimmed.startsWith("- ")) {
                    style(b, colors.annotation, lineStart + (line.length - trimmed.length), lineStart + trimmed.length)
                }
            }
            if (lineEnd >= n) break
            lineStart = lineEnd + 1
        }
        return b.toAnnotatedString()
    }

    /** Markdown 代码块的 info string → Lang（kotlin / js / py 这些名字不是扩展名） */
    private fun langForFence(info: String): Lang = when (info.lowercase()) {
        "kotlin", "kt", "kts" -> Lang.KOTLIN
        "js", "javascript", "jsx", "node" -> Lang.JAVASCRIPT
        "ts", "typescript", "tsx" -> Lang.TYPESCRIPT
        "py", "python" -> Lang.PYTHON
        "sh", "bash", "shell", "zsh", "console" -> Lang.SHELL
        "rs", "rust" -> Lang.RUST
        "go", "golang" -> Lang.GO
        "c" -> Lang.C
        "cpp", "c++", "cxx" -> Lang.CPP
        "java" -> Lang.JAVA
        "cs", "csharp" -> Lang.CSHARP
        "xml" -> Lang.XML
        "html" -> Lang.HTML
        "css", "scss" -> Lang.CSS
        "json", "jsonc" -> Lang.JSON
        "sql" -> Lang.SQL
        "yml", "yaml" -> Lang.YAML
        "lua" -> Lang.LUA
        "gradle" -> Lang.GRADLE
        "smali" -> Lang.SMALI
        "dart" -> Lang.DART
        else -> langFor("x.$info")
    }

    // ---------------- Markdown ----------------

    private fun highlightMarkdown(text: String, colors: CodeColors): AnnotatedString {
        val b = AnnotatedString.Builder(text)
        val n = text.length
        var lineStart = 0
        var fence: String? = null
        var fenceLang = Lang.PLAIN
        while (lineStart <= n) {
            val lineEnd = text.indexOf('\n', lineStart).let { if (it < 0) n else it }
            val line = text.substring(lineStart, lineEnd)
            val trimmed = line.trimStart()
            val indent = line.length - trimmed.length

            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                val mark = trimmed.take(3)
                if (fence == null) {
                    fence = mark
                    val info = trimmed.removePrefix(mark).trim().substringBefore(' ')
                    fenceLang = if (info.isBlank()) Lang.PLAIN else langForFence(info)
                    style(b, colors.comment, lineStart, lineEnd, bold = true)
                } else if (trimmed.startsWith(fence)) {
                    fence = null
                    style(b, colors.comment, lineStart, lineEnd, bold = true)
                }
                if (lineEnd >= n) break
                lineStart = lineEnd + 1
                continue
            }

            if (fence != null) {
                if (fenceLang != Lang.PLAIN && fenceLang != Lang.MARKDOWN && line.isNotBlank()) {
                    val inner = highlight(line, fenceLang, colors)
                    inner.spanStyles.forEach { s ->
                        b.addStyle(s.item, lineStart + s.start, lineStart + s.end)
                    }
                } else {
                    style(b, colors.string, lineStart, lineEnd)
                }
                if (lineEnd >= n) break
                lineStart = lineEnd + 1
                continue
            }

            when {
                trimmed.startsWith("#") -> {
                    val level = trimmed.takeWhile { it == '#' }.length
                    if (level in 1..6 && trimmed.length > level && trimmed[level] == ' ') {
                        style(b, colors.heading, lineStart + indent, lineEnd, bold = true)
                    }
                }
                trimmed.startsWith(">") ->
                    style(b, colors.comment, lineStart, lineEnd, italic = true)
                Regex("^[-*+]\\s").containsMatchIn(trimmed) -> {
                    val at = lineStart + indent
                    style(b, colors.annotation, at, at + 1, bold = true)
                }
                Regex("^\\d+\\.\\s").containsMatchIn(trimmed) -> {
                    val dot = line.indexOf('.', lineStart)
                    if (dot in lineStart until lineEnd) style(b, colors.annotation, lineStart + indent, dot + 1, bold = true)
                }
                lineStart + indent < lineEnd && text[lineStart + indent] == '|' ->
                    style(b, colors.punctuation, lineStart, lineEnd)
                trimmed.startsWith("---") || trimmed.startsWith("***") ->
                    style(b, colors.comment, lineStart, lineEnd, bold = true)
            }

            // 行内：`code`、**bold**、*italic*、[text](url)、<url>
            var i = lineStart
            while (i < lineEnd) {
                when {
                    text[i] == '`' -> {
                        val close = text.indexOf('`', i + 1)
                        if (close in (i + 1) until lineEnd) {
                            style(b, colors.string, i, close + 1)
                            i = close + 1
                            continue
                        }
                    }
                    text.startsWith("**", i) || text.startsWith("__", i) -> {
                        val mark = text.substring(i, i + 2)
                        val close = text.indexOf(mark, i + 2)
                        if (close in (i + 2) until lineEnd) {
                            style(b, colors.tag, i, close + 2, bold = true)
                            i = close + 2
                            continue
                        }
                    }
                    text.startsWith("![", i) || text[i] == '[' -> {
                        val open = if (text[i] == '!') i + 2 else i + 1
                        val close = text.indexOf(']', open)
                        if (close in open until lineEnd) {
                            val op = if (close + 1 < lineEnd && text[close + 1] == '(') text.indexOf('(', close) else -1
                            val cl = if (op >= 0) text.indexOf(')', op) else -1
                            val end = if (cl in (op + 1)..lineEnd) cl + 1 else close + 1
                            style(b, colors.link, i, end)
                            i = end
                            continue
                        }
                    }
                    text[i] == '<' -> {
                        val close = text.indexOf('>', i)
                        if (close in (i + 1)..lineEnd) {
                            style(b, colors.link, i, close + 1)
                            i = close + 1
                            continue
                        }
                    }
                    text[i] == '*' || text[i] == '_' -> {
                        val close = text.indexOf(text[i], i + 1)
                        if (close in (i + 1) until lineEnd) {
                            style(b, colors.tag, i, close + 1, italic = true)
                            i = close + 1
                            continue
                        }
                    }
                }
                i++
            }

            if (lineEnd >= n) break
            lineStart = lineEnd + 1
        }
        return b.toAnnotatedString()
    }

    // ---------------- 兼容旧接口 ----------------

    /** 供补全引擎取得当前语言的关键字表 */
    fun keywordsOf(lang: Lang): Set<String> = dialectOf(lang).keywords

    fun typesOf(lang: Lang): Set<String> = dialectOf(lang).types

    fun snippetsFor(lang: Lang): List<SnippetDef> = CompletionEngine.snippetsFor(lang)

    /**
     * 语法高亮的 VisualTransformation。
     * 缓存上一次的结果：滚动、弹出菜单等引起的重组不会重复着色。
     */
    class CodeHighlightTransformation(
        private val lang: Lang,
        private val colors: CodeColors = DarkCode
    ) : VisualTransformation {
        private var lastText: String? = null
        private var lastLang: Lang? = null
        private var lastColors: CodeColors? = null
        private var lastResult: AnnotatedString? = null

        override fun filter(text: AnnotatedString): TransformedText {
            val raw = text.text
            val cached = lastResult
            if (cached != null && lastText === raw && lastLang == lang && lastColors == colors) {
                return TransformedText(cached, OffsetMapping.Identity)
            }
            val out = highlight(raw, lang, colors)
            lastText = raw
            lastLang = lang
            lastColors = colors
            lastResult = out
            return TransformedText(out, OffsetMapping.Identity)
        }
    }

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

    /** 用用户插件里的规则着色：块注释 → 行注释 → 字符串 → 数字 → 关键字 */
    fun highlightPlugin(text: String, plugin: SyntaxPlugin, colors: CodeColors): AnnotatedString {
        val b = AnnotatedString.Builder(text)
        val busy = BooleanArray(text.length)
        fun mark(from: Int, to: Int) {
            for (i in from.coerceAtLeast(0) until to.coerceAtMost(text.length)) busy[i] = true
        }

        plugin.blockStart?.let { bs ->
            val be = plugin.blockEnd ?: return@let
            var at = text.indexOf(bs)
            while (at >= 0) {
                val close = text.indexOf(be, at + bs.length)
                val stop = if (close < 0) text.length else close + be.length
                style(b, colors.comment, at, stop, italic = true)
                mark(at, stop)
                at = if (close < 0) -1 else text.indexOf(bs, stop)
            }
        }

        plugin.lineComment?.let { lc ->
            var lineStart = 0
            while (lineStart <= text.length) {
                val nl = text.indexOf('\n', lineStart).let { if (it < 0) text.length else it }
                val c = text.indexOf(lc, lineStart)
                if (c in lineStart until nl) {
                    style(b, colors.comment, c, nl, italic = true)
                    mark(c, nl)
                }
                lineStart = nl + 1
            }
        }

        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (ch == '"' || ch == '\'' || ch == '`') {
                var j = i + 1
                while (j < text.length) {
                    if (text[j] == '\\' && j + 1 < text.length) { j += 2; continue }
                    if (text[j] == ch) { j++; break }
                    if (text[j] == '\n' && ch != '`') break
                    j++
                }
                val stop = j.coerceAtMost(text.length)
                style(b, colors.string, i, stop)
                mark(i, stop)
                i = stop
                continue
            }
            i++
        }

        Regex("""\b\d+(\.\d+)?\b""").findAll(text).forEach { m ->
            if (!busy.getOrElse(m.range.first) { false }) {
                style(b, colors.number, m.range.first, m.range.last + 1)
            }
        }

        if (plugin.keywords.isNotEmpty()) {
            val word = Regex("""[A-Za-z_][A-Za-z0-9_]*""")
            val set = if (plugin.caseInsensitive) plugin.keywords.map { it.lowercase() }.toSet() else plugin.keywords
            word.findAll(text).forEach { m ->
                val w = if (plugin.caseInsensitive) m.value.lowercase() else m.value
                if (w in set && !busy.getOrElse(m.range.first) { false }) {
                    style(b, colors.keyword, m.range.first, m.range.last + 1, bold = true)
                }
            }
        }
        return b.toAnnotatedString()
    }

    fun pluginTransformation(plugin: SyntaxPlugin, colors: CodeColors): VisualTransformation =
        object : VisualTransformation {
            private var last: String? = null
            private var cached: AnnotatedString? = null
            override fun filter(text: AnnotatedString): TransformedText {
                val raw = text.text
                val out = if (raw === last && cached != null) cached!! else highlightPlugin(raw, plugin, colors)
                    .also { last = raw; cached = it }
                return TransformedText(out, OffsetMapping.Identity)
            }
        }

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
