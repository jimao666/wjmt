package com.suibian.sunfile.data

/** Bounded read-only outline for JSON and a deliberately small YAML subset. */
object StructuredDocument {
    const val MAX_CHARS = 2 * 1024 * 1024
    const val MAX_NODES = 100_000
    const val MAX_DEPTH = 128
    data class Node(val path: String, val label: String, val kind: String, val summary: String, val depth: Int, val line: Int,
        var startOffset: Int = 0, var endOffset: Int = startOffset)
    data class Result(val format: String, val nodes: List<Node>, val complete: Boolean, val diagnostics: List<String>)

    fun parseJson(text: String): Result {
        if (text.length > MAX_CHARS) return Result("JSON", emptyList(), false, listOf("JSON 超过 2 Mi 字符"))
        val parser = JsonParser(text)
        return try {
            val nodes = parser.parse()
            Result("JSON", nodes, true, emptyList())
        } catch (error: ParseFailure) {
            Result("JSON", parser.partial, false, listOf("第 ${error.line + 1} 行，第 ${error.column + 1} 列：${error.message}"))
        }
    }

    /** Supported subset: indentation mappings/sequences and simple quoted/unquoted scalars; no aliases/tags/flow collections. */
    fun parseYaml(text: String): Result {
        if (text.length > MAX_CHARS) return Result("YAML", emptyList(), false, listOf("YAML 超过 2 Mi 字符"))
        val nodes = ArrayList<Node>()
        val warnings = ArrayList<String>()
        val parents = ArrayList<Pair<Int, String>>()
        val lastSequenceIndex = HashMap<Pair<String, Int>, Int>()
        val mappingKeys = HashMap<String, MutableSet<String>>()
        val childIndent = HashMap<String, Int>()
        var truncated = false
        val lineStarts = IntArray(text.count { it == '\n' } + 1)
        var lineCursor = 0
        text.forEachIndexed { index, c -> if (c == '\n' && lineCursor + 1 < lineStarts.size) { lineCursor++; lineStarts[lineCursor] = index + 1 } }
        text.lineSequence().forEachIndexed { lineNumber, raw ->
            val startOffset = lineStarts[lineNumber]
            if (Thread.currentThread().isInterrupted) throw java.util.concurrent.CancellationException("结构解析已取消")
            val withoutCr = raw.removeSuffix("\r")
            val clean = withoutCr.trimStart()
            if (clean.isBlank() || clean.startsWith("#") || clean == "---" || clean == "...") return@forEachIndexed
            if ('\t' in withoutCr.takeWhile { it.isWhitespace() }) { warnings += "第 ${lineNumber + 1} 行：YAML缩进含Tab，不支持"; return@forEachIndexed }
            val indent = withoutCr.length - clean.length
            while (parents.isNotEmpty() && indent <= parents.last().first) parents.removeAt(parents.lastIndex)
            val parentPath = parents.lastOrNull()?.second.orEmpty()
            val parentDepth = parents.size
            if (parentDepth > MAX_DEPTH) { warnings += "第 ${lineNumber + 1} 行超过深度限制"; truncated = true; return@forEachIndexed }
            val parentExpectedIndent = parents.lastOrNull()?.let { childIndent[it.second] }
            if (parents.isNotEmpty() && parentExpectedIndent != null && indent < parentExpectedIndent) {
                warnings += "第 ${lineNumber + 1} 行：同一对象子项缩进不一致"
            }
            val sequence = clean.startsWith("- ") || clean == "-"
            var label = clean
            var value = ""
            var kind = "scalar"
            if (sequence) {
                val sequenceKey = parentPath to indent
                val ix = (lastSequenceIndex[sequenceKey] ?: -1) + 1
                lastSequenceIndex[sequenceKey] = ix
                label = "[$ix]"
                value = stripYamlComment(clean.removePrefix("-").trim())
            } else {
                val colon = clean.indexOf(':')
                if (colon <= 0) { warnings += "第 ${lineNumber + 1} 行：仅支持 key: value 或 - item"; return@forEachIndexed }
                label = clean.substring(0, colon).trim().removeSurrounding("\"", "\"").removeSurrounding("'", "'")
                val seenKeys = mappingKeys.getOrPut(parentPath) { linkedSetOf() }
                if (!seenKeys.add(label)) warnings += "第 ${lineNumber + 1} 行：YAML对象存在重复key '$label'"
                value = stripYamlComment(clean.substring(colon + 1).trim())
            }
            val safeLabel = if (sequence) label else pathKey(label)
            val path = if (parentPath.isEmpty()) safeLabel else "$parentPath.$safeLabel"
            val collection = value.isEmpty() || value == "|" || value == ">"
            kind = yamlKind(value)
            if (kind == "unsupported-scalar") warnings += "第 ${lineNumber + 1} 行：YAML anchor/alias/tag 不展开，按标量显示"
            val summary = if (collection) "" else scalarSummary(value)
            if (nodes.size >= MAX_NODES) { truncated = true; return@forEachIndexed }
            nodes += Node(path, label, kind, summary, parentDepth, lineNumber, startOffset + indent, startOffset + withoutCr.length)
            if (collection) parents += indent to path
        }
        if (truncated) warnings += "YAML结构树达到节点或深度上限"
        return Result("YAML 子集", nodes, warnings.isEmpty() && !truncated, warnings.distinct().take(200))
    }

    private fun stripYamlComment(value: String): String {
        var single = false; var double = false
        for (i in value.indices) {
            when (value[i]) {
                '\'' -> if (!double) single = !single
                '"' -> if (!single && (i == 0 || value[i - 1] != '\\')) double = !double
                '#' -> if (!single && !double && (i == 0 || value[i - 1].isWhitespace())) return value.substring(0, i).trimEnd()
            }
        }
        return value.trim()
    }

    private fun yamlKind(value: String): String = when {
        value.isEmpty() || value == "|" || value == ">" -> "mapping/sequence"
        value.equals("null", true) || value == "~" -> "null"
        value.equals("true", true) || value.equals("false", true) -> "boolean"
        value.matches(Regex("[-+]?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][-+]?[0-9]+)?")) -> "number"
        value.startsWith("&") || value.startsWith("*") || value.startsWith("!") -> "unsupported-scalar"
        else -> "scalar"
    }

    private fun pathKey(value: String): String = value.replace("~", "~0").replace("/", "~1").replace(".", "~2").replace("[", "~3").replace("]", "~4")

    private fun scalarSummary(value: String): String = value.take(240).let { if (value.length > 240) "$it…" else it }

    private class ParseFailure(val line: Int, val column: Int, message: String) : RuntimeException(message)
    private class JsonParser(private val input: String) {
        val partial = ArrayList<Node>()
        private var at = 0
        private var line = 0
        private fun fail(message: String): Nothing {
            val start = input.lastIndexOf('\n', (at - 1).coerceAtLeast(0)) + 1
            throw ParseFailure(line, (at - start).coerceAtLeast(0), message)
        }
        private fun ws() { while (at < input.length && input[at].isWhitespace()) { if (input[at] == '\n') line++; at++ } }
        private fun take(c: Char): Boolean { ws(); if (at < input.length && input[at] == c) { at++; return true }; return false }
        private fun expect(c: Char) { if (!take(c)) fail("期望 '$c'") }
        private fun string(): String {
            ws(); expect('"'); val out = StringBuilder()
            while (at < input.length) {
                val c = input[at++]
                if (c == '"') return out.toString()
                if (c == '\\') {
                    if (at >= input.length) fail("字符串转义未完成")
                    when (val e = input[at++]) {
                        '"', '\\', '/' -> out.append(e)
                        'b' -> out.append('\b'); 'f' -> out.append('\u000c'); 'n' -> out.append('\n'); 'r' -> out.append('\r'); 't' -> out.append('\t')
                        'u' -> {
                            if (at + 4 > input.length) fail("Unicode转义不足4位")
                            val hex = input.substring(at, at + 4)
                            val code = hex.toIntOrNull(16) ?: fail("Unicode转义无效")
                            at += 4
                            if (code in 0xD800..0xDBFF) {
                                if (at + 6 > input.length || input[at] != '\\' || input[at + 1] != 'u') fail("高位代理缺少低位代理")
                                val lowHex = input.substring(at + 2, at + 6)
                                val low = lowHex.toIntOrNull(16) ?: fail("低位代理无效")
                                if (low !in 0xDC00..0xDFFF) fail("低位代理范围无效")
                                val cp = 0x10000 + ((code - 0xD800) shl 10) + (low - 0xDC00)
                                out.appendCodePoint(cp); at += 6
                            } else if (code in 0xDC00..0xDFFF) fail("孤立低位代理")
                            else out.append(code.toChar())
                        }
                        else -> fail("未知转义符")
                    }
                } else {
                    if (c.code < 0x20) fail("字符串包含控制字符")
                    out.append(c)
                }
            }
            fail("字符串未闭合")
        }
        private val numberPattern = Regex("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?")
        private fun scalar(path: String, label: String, depth: Int): Node {
            ws(); val start = at
            while (at < input.length && input[at] !in charArrayOf(',', '}', ']', '\n', '\r', ' ', '\t')) at++
            if (at == start) fail("期望标量")
            val token = input.substring(start, at)
            val kind = when (token) {
                "true", "false" -> "boolean"
                "null" -> "null"
                else -> { if (!numberPattern.matches(token)) fail("非法JSON标量：$token"); "number" }
            }
            return Node(path, label, kind, scalarSummary(token), depth, line, start, at)
        }
        fun parse(): List<Node> {
            ws(); value("$", "root", 0); ws(); if (at != input.length) fail("根值后有多余内容")
            return partial.toList()
        }
        private fun value(path: String, label: String, depth: Int) {
            if (depth > MAX_DEPTH) fail("超过深度上限 $MAX_DEPTH")
            if (partial.size >= MAX_NODES) fail("超过节点上限 $MAX_NODES")
            ws(); if (at >= input.length) fail("意外结束")
            when (input[at]) {
                '{' -> {
                    val nodeIndex = partial.size
                    val start = at
                    partial += Node(path, label, "object", "", depth, line, start, start); at++; ws(); val keys = HashSet<String>()
                    if (take('}')) { partial[nodeIndex].endOffset = at; return }
                    while (true) {
                        ws(); if (at >= input.length || input[at] != '"') fail("对象key必须是字符串")
                        val keyStart = at
                        val key = string()
                        val keyEnd = at
                        if (!keys.add(key)) fail("对象中存在重复key：$key")
                        expect(':')
                        val escapedKey = "/" + key.replace("~", "~0").replace("/", "~1").replace(".", "~2").replace("[", "~3").replace("]", "~4")
                        val childPath = if (path == "$") "$$escapedKey" else "$path$escapedKey"
                        val childIndex = partial.size
                        value(childPath, key, depth + 1)
                        if (partial.size > childIndex) {
                            partial[childIndex].startOffset = keyStart
                            partial[childIndex].endOffset = maxOf(keyEnd, partial[childIndex].endOffset)
                        }
                        ws()
                        if (take('}')) break
                        expect(',')
                    }
                    partial[nodeIndex].endOffset = at
                }
                '[' -> {
                    val nodeIndex = partial.size
                    val start = at
                    partial += Node(path, label, "array", "", depth, line, start, start); at++; ws(); if (take(']')) { partial[nodeIndex].endOffset = at; return }
                    var ix = 0
                    while (true) {
                        val child = "[$ix]"; value("$path$child", child, depth + 1); ix++; ws()
                        if (take(']')) break
                        expect(',')
                    }
                    partial[nodeIndex].endOffset = at
                }
                '"' -> {
                    val start = at
                    val value = string()
                    partial += Node(path, label, "string", scalarSummary(value), depth, line, start, at)
                }
                else -> partial += scalar(path, label, depth)
            }
        }
    }
}
