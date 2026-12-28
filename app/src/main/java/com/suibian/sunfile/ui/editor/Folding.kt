package com.suibian.sunfile.ui.editor

/** 0-based 行号，折叠时隐藏 startLine+1..endLine。 */
data class FoldRegion(val startLine: Int, val endLine: Int)

/**
 * 轻量通用的花括号折叠扫描。注释和字符串状态来自当前语法插件，
 * 避免把注释/字符串里的 `{` 当成折叠起点。后续插件可在此扩展缩进或自定义折叠规则。
 */
fun computeFoldRegions(
    text: String,
    lineComment: String?,
    blockStart: String?,
    blockEnd: String?,
    foldStart: String? = null,
    foldEnd: String? = null
): List<FoldRegion> {
    if (text.isEmpty()) return emptyList()
    val regions = ArrayList<FoldRegion>()
    val stack = ArrayList<Int>()
    var line = 0
    var i = 0
    var inLineComment = false
    var inBlockComment = false
    var quote: Char? = null
    var escape = false
    while (i < text.length) {
        val c = text[i]
        if (c == '\n') {
            line++
            inLineComment = false
            if (quote == '"' || quote == '\'') {
                quote = null
                escape = false
            }
            i++
            continue
        }
        if (inLineComment) {
            i++
            continue
        }
        if (inBlockComment) {
            if (blockEnd != null && text.startsWith(blockEnd, i)) {
                inBlockComment = false
                i += blockEnd.length
            } else i++
            continue
        }
        if (quote != null) {
            if (escape) {
                escape = false
                i++
                continue
            }
            if (c == '\\') {
                escape = true
                i++
                continue
            }
            if (c == quote) quote = null
            i++
            continue
        }
        if (lineComment != null && text.startsWith(lineComment, i)) {
            inLineComment = true
            i += lineComment.length
            continue
        }
        if (blockStart != null && blockEnd != null && text.startsWith(blockStart, i)) {
            inBlockComment = true
            i += blockStart.length
            continue
        }
        if (c == '"' || c == '\'' || c == '`') {
            quote = c
            i++
            continue
        }
        if (!foldStart.isNullOrEmpty() && !foldEnd.isNullOrEmpty()) {
            if (text.startsWith(foldStart, i)) {
                stack.add(line)
                i += foldStart.length
                continue
            }
            if (text.startsWith(foldEnd, i)) {
                if (stack.isNotEmpty()) {
                    val start = stack.removeAt(stack.lastIndex)
                    if (line > start) regions.add(FoldRegion(start, line))
                }
                i += foldEnd.length
                continue
            }
        }
        if (c == '{') {
            stack.add(line)
            i++
            continue
        }
        if (c == '}') {
            if (stack.isNotEmpty()) {
                val start = stack.removeAt(stack.lastIndex)
                if (line > start) regions.add(FoldRegion(start, line))
            }
            i++
            continue
        }
        i++
    }
    return regions
}


/**
 * 参考线/续行缩进使用的括号块：圆括号、方括号、花括号，忽略注释与字符串内的括号。
 * 只返回跨行块；同一行内的括号不产生参考线，也不参与续行层级。
 */
fun computeBracketRegions(
    text: String,
    lineComment: String?,
    blockStart: String?,
    blockEnd: String?
): List<FoldRegion> {
    if (text.isEmpty()) return emptyList()
    val regions = ArrayList<FoldRegion>()
    val round = ArrayList<Int>()
    val square = ArrayList<Int>()
    val curly = ArrayList<Int>()
    var line = 0
    var i = 0
    var inLineComment = false
    var inBlockComment = false
    var quote: Char? = null
    var escape = false
    while (i < text.length) {
        val c = text[i]
        if (c == '\n') {
            line++
            inLineComment = false
            if (quote == '"' || quote == '\'') {
                quote = null
                escape = false
            }
            i++
            continue
        }
        if (inLineComment) { i++; continue }
        if (inBlockComment) {
            if (blockEnd != null && text.startsWith(blockEnd, i)) {
                inBlockComment = false
                i += blockEnd.length
            } else i++
            continue
        }
        if (quote != null) {
            if (escape) { escape = false; i++; continue }
            if (c == '\\') { escape = true; i++; continue }
            if (c == quote) quote = null
            i++
            continue
        }
        if (lineComment != null && text.startsWith(lineComment, i)) {
            inLineComment = true
            i += lineComment.length
            continue
        }
        if (blockStart != null && blockEnd != null && text.startsWith(blockStart, i)) {
            inBlockComment = true
            i += blockStart.length
            continue
        }
        if (c == '"' || c == '\'' || c == '`') { quote = c; i++; continue }
        when (c) {
            '(' -> round.add(line)
            '[' -> square.add(line)
            '{' -> curly.add(line)
            ')' -> if (round.isNotEmpty()) {
                val start = round.removeAt(round.lastIndex)
                if (line > start) regions.add(FoldRegion(start, line))
            }
            ']' -> if (square.isNotEmpty()) {
                val start = square.removeAt(square.lastIndex)
                if (line > start) regions.add(FoldRegion(start, line))
            }
            '}' -> if (curly.isNotEmpty()) {
                val start = curly.removeAt(curly.lastIndex)
                if (line > start) regions.add(FoldRegion(start, line))
            }
        }
        i++
    }
    return regions
}
