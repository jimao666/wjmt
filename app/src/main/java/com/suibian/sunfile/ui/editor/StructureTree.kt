package com.suibian.sunfile.ui.editor

/** Bounded lightweight structural tree, not a compiler AST. Ranges are UTF-16 offsets. */
data class StructureNode(
    val kind: String,
    val label: String,
    val startOffset: Int,
    val endOffset: Int,
    val startLine: Int,
    val endLine: Int,
    val children: List<StructureNode> = emptyList()
)

data class StructureTree(val roots: List<StructureNode>, val truncated: Boolean, val diagnostics: List<String>)

object StructureTreeParser {
    const val MAX_CHARS = 2_000_000
    const val MAX_NODES = 100_000
    const val MAX_DEPTH = 256
    private data class MutableNode(val kind: String, val label: String, val start: Int, val line: Int, val children: MutableList<MutableNode> = mutableListOf(), var end: Int = -1, var endLine: Int = -1)
    private data class Open(val char: Char, val node: MutableNode)

    fun parse(text: String, lineComment: String? = "//", blockStart: String? = "/*", blockEnd: String? = "*/"): StructureTree {
        val diagnostics = mutableListOf<String>()
        val bounded = if (text.length > MAX_CHARS) text.substring(0, MAX_CHARS) else text
        val truncated = bounded.length != text.length
        if (truncated) diagnostics += "输入超过 2 Mi 字符，树被截断"
        val roots = mutableListOf<MutableNode>()
        val stack = mutableListOf<Open>()
        var nodes = 0
        var line = 0
        var i = 0
        var lineStart = 0
        var inLine = false
        var inBlock = false
        var quote: Char? = null
        var escaped = false
        fun container(): MutableList<MutableNode> = stack.lastOrNull()?.node?.children ?: roots
        fun labelAt(offset: Int): String {
            var start = offset - 1
            while (start >= lineStart && bounded[start].isWhitespace()) start--
            if (start < lineStart) return "block"
            var from = start
            while (from >= lineStart && (bounded[from].isLetterOrDigit() || bounded[from] == '_' || bounded[from] == '$')) from--
            val candidate = bounded.substring(from + 1, start + 1)
            // Bound label extraction to a short suffix; a pathological minified line must not become quadratic.
            var prefixStart = lineStart
            while (prefixStart < offset && bounded[prefixStart].isWhitespace()) prefixStart++
            val linePrefix = bounded.substring(prefixStart, offset)
            val keywords = setOf("class", "interface", "enum", "object", "struct", "fun", "function", "def", "fn", "if", "else", "for", "while", "switch", "try", "catch", "finally", "namespace", "package", "impl", "match")
            // Limit declaration/keyword lookup to the current line; a preceding `class A`
            // must not mislabel a later `{` (such as the body of an `if`) as `class A`.
            val named = Regex("\\b(class|interface|enum|object|struct|fun|function|def|fn|namespace|package|impl)\\s+([A-Za-z_$][A-Za-z0-9_$]*)").findAll(linePrefix).lastOrNull()
            val lineKeyword = linePrefix.split(Regex("[^A-Za-z0-9_$]+")).lastOrNull { it in keywords }
            val keyword = lineKeyword ?: named?.groupValues?.get(1)
            val declared = named?.groupValues?.get(2).takeIf { named?.groupValues?.get(1) == keyword }
            return when {
                declared != null -> "$keyword $declared"
                keyword != null && candidate.isNotEmpty() && keyword in setOf("class", "interface", "enum", "object", "struct", "fun", "function", "def", "fn", "namespace", "package", "impl") -> "$keyword $candidate"
                keyword != null -> keyword
                candidate.isNotEmpty() -> candidate
                else -> "block"
            }
        }
        while (i < bounded.length && nodes < MAX_NODES) {
            val c = bounded[i]
            if (c == '\n') { line++; lineStart = i + 1; inLine = false; if (quote == '\'' || quote == '"') { quote = null; escaped = false }; i++; continue }
            if (inLine) { i++; continue }
            if (inBlock) {
                if (blockEnd != null && bounded.startsWith(blockEnd, i)) { inBlock = false; i += blockEnd.length } else i++
                continue
            }
            if (quote != null) {
                if (escaped) { escaped = false; i++; continue }
                if (c == '\\') { escaped = true; i++; continue }
                if (c == quote) quote = null
                i++; continue
            }
            if (lineComment != null && bounded.startsWith(lineComment, i)) { inLine = true; i += lineComment.length; continue }
            if (blockStart != null && blockEnd != null && bounded.startsWith(blockStart, i)) { inBlock = true; i += blockStart.length; continue }
            if (c == '\'' || c == '"' || c == '`') { quote = c; i++; continue }
            if (c == '{' || c == '[' || c == '(') {
                if (stack.size >= MAX_DEPTH) {
                    diagnostics += "第 ${line + 1} 行超过最大嵌套深度 $MAX_DEPTH，后续分组结构被忽略"
                    i++
                    continue
                }
                val kind = when (c) { '{' -> "block"; '[' -> "array"; else -> "group" }
                val node = MutableNode(kind, labelAt(i), i, line)
                container() += node
                nodes++
                stack += Open(c, node)
            } else if (c == '}' || c == ']' || c == ')') {
                val expected = when (c) { '}' -> '{'; ']' -> '['; else -> '(' }
                val match = stack.indexOfLast { it.char == expected }
                if (match >= 0) {
                    while (stack.lastIndex > match) {
                        val unclosed = stack.removeAt(stack.lastIndex).node
                        unclosed.end = i
                        unclosed.endLine = line
                        diagnostics += "分隔符类型不匹配，自动结束 ${unclosed.label}"
                    }
                    val node = stack.removeAt(stack.lastIndex).node
                    node.end = i + 1
                    node.endLine = line
                } else diagnostics += "第 ${line + 1} 行存在多余或不匹配闭合符 $c"
            }
            i++
        }
        if (nodes >= MAX_NODES && i < bounded.length) { diagnostics += "节点超过 100000，树被截断" }
        while (stack.isNotEmpty()) {
            val node = stack.removeAt(stack.lastIndex).node
            node.end = bounded.length; node.endLine = line
            diagnostics += "未闭合结构：${node.label}"
        }
        fun freeze(node: MutableNode): StructureNode = StructureNode(node.kind, node.label, node.start, node.end.coerceAtLeast(node.start), node.line, node.endLine.coerceAtLeast(node.line), node.children.map(::freeze))
        return StructureTree(roots.map(::freeze), truncated || nodes >= MAX_NODES, diagnostics.distinct())
    }
}
