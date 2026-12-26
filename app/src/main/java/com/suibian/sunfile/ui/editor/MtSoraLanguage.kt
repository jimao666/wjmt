package com.suibian.sunfile.ui.editor

import android.os.Bundle
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import io.github.rosemoe.sora.lang.EmptyLanguage
import io.github.rosemoe.sora.lang.analysis.AnalyzeManager
import io.github.rosemoe.sora.lang.analysis.StyleReceiver
import io.github.rosemoe.sora.lang.analysis.SimpleAnalyzeManager
import io.github.rosemoe.sora.lang.styling.CodeBlock
import io.github.rosemoe.sora.lang.styling.Span
import io.github.rosemoe.sora.lang.styling.SpanFactory
import io.github.rosemoe.sora.lang.styling.Spans
import io.github.rosemoe.sora.lang.styling.Styles
import io.github.rosemoe.sora.lang.styling.TextStyle
import io.github.rosemoe.sora.text.CharPosition
import io.github.rosemoe.sora.text.ContentReference
import io.github.rosemoe.sora.widget.SymbolPairMatch
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme

/**
 * 把现有的 MT 语法插件桥接到官方 Sora Editor 的 Language 接口。
 * 分词仍然由我们的 SyntaxTokenizer 完成；Sora 只负责它的排版、绘制和样式应用。
 */
class MtSoraLanguage(
    private val plugin: SyntaxPlugin,
    private val fallback: Map<String, Color>
) : EmptyLanguage() {
    private val manager = MtAnalyzeManager(plugin, fallback)

    override fun getAnalyzeManager(): AnalyzeManager = manager

    override fun useTab(): Boolean = true

    override fun getIndentAdvance(content: ContentReference, line: Int, column: Int): Int {
        val text = runCatching { content.getLine(line) }.getOrNull() ?: return 0
        var cols = 0
        for (i in 0 until minOf(column, text.length)) {
            cols += if (text[i] == '\t') 4 else 1
        }
        return cols
    }

    override fun getSymbolPairs(): SymbolPairMatch = EmptyLanguage.EMPTY_SYMBOL_PAIRS

    override fun destroy() {
        manager.destroy()
    }

    companion object {
        private val scopes = listOf(
            "text", "keyword", "string", "comment", "number", "annotation",
            "tag", "function", "type", "property", "literal", "operator",
            "punctuation", "variable", "heading", "link"
        )

        private const val COLOR_BASE = 100

        fun colorId(scope: String): Int {
            val base = scope.lowercase().substringBefore('.')
            val idx = scopes.indexOf(base)
            return COLOR_BASE + if (idx >= 0) idx else 0
        }

        /** 将 MT token 颜色写入 Sora 的 EditorColorScheme（使用自定义颜色 id 100+）。 */
        fun installColors(scheme: EditorColorScheme, plugin: SyntaxPlugin, fallback: Map<String, Color>) {
            scopes.forEachIndexed { idx, scope ->
                val argb = runCatching { styleFor(plugin, fallback, scope).color.toArgb() }
                    .getOrElse { android.graphics.Color.BLACK }
                runCatching { scheme.setColor(COLOR_BASE + idx, argb) }
            }
        }
    }
}

private class MtAnalyzeManager(
    private val plugin: SyntaxPlugin,
    private val fallback: Map<String, Color>
) : SimpleAnalyzeManager<Unit>() {

    override fun analyze(text: StringBuilder, delegate: Delegate<Unit>): Styles {
        val raw = text.toString()
        val tokens = runCatching { SyntaxTokenizer.tokenize(raw, plugin) }.getOrDefault(emptyList())
        val spans = TokenSpans(raw, tokens, plugin, fallback)
        val styles = Styles(spans)
        val folds = runCatching {
            computeFoldRegions(
                raw,
                plugin.lineComment,
                plugin.blockStart,
                plugin.blockEnd,
                plugin.foldStart,
                plugin.foldEnd
            )
        }.getOrDefault(emptyList())
        val lineStarts = buildLineStarts(raw)
        fun lineText(line: Int): String {
            if (line < 0 || line >= lineStarts.size) return ""
            val s = lineStarts[line]
            val e = if (line + 1 < lineStarts.size) lineStarts[line + 1] - 1 else raw.length
            return if (e >= s) raw.substring(s, e.coerceAtMost(raw.length)) else ""
        }
        fun indentColumns(line: Int): Int {
            val t = lineText(line)
            var cols = 0
            var i = 0
            while (i < t.length && (t[i] == ' ' || t[i] == '\t')) {
                cols += if (t[i] == '\t') 4 else 1
                i++
            }
            return cols
        }
        for (region in folds) {
            if (region.endLine <= region.startLine) continue
            if (region.endLine >= lineStarts.size) continue
            val startIndent = indentColumns(region.startLine)
            var col = if (region.startLine + 1 <= region.endLine) indentColumns(region.startLine + 1) else startIndent + 4
            if (col <= startIndent) col = startIndent + 4
            val block = CodeBlock()
            block.startLine = region.startLine
            block.startColumn = col
            block.endLine = region.endLine
            block.endColumn = col
            block.toBottomOfEndLine = false
            styles.addCodeBlock(block)
        }
        runCatching { styles.blocks.sortWith(CodeBlock.COMPARATOR_END) }
        return styles
    }
}

private fun buildLineStarts(text: String): IntArray {
    val out = ArrayList<Int>()
    out.add(0)
    var i = 0
    while (i < text.length) {
        if (text[i] == '\n') out.add(i + 1)
        i++
    }
    return out.toIntArray()
}

/**
 * 按行分组的 Sora Spans 实现。token 来自我们现有的 SyntaxTokenizer。
 */
private class TokenSpans(
    text: String,
    tokens: List<SyntaxToken>,
    plugin: SyntaxPlugin,
    fallback: Map<String, Color>
) : Spans {
    private val lines: List<List<Span>>

    init {
        val starts = buildLineStarts(text)
        val lineCount = starts.size
        val mutable = ArrayList<MutableList<Span>>(lineCount)
        repeat(lineCount) { mutable.add(ArrayList()) }
        val textLen = text.length

        for (token in tokens) {
            val a = token.start.coerceIn(0, textLen)
            val b = token.end.coerceIn(a, textLen)
            if (a >= b) continue
            var line = lineOf(starts, a)
            var pos = a
            while (pos < b && line < lineCount) {
                val lineStart = starts[line]
                val lineEnd = if (line + 1 < lineCount) starts[line + 1] - 1 else textLen
                val segEnd = minOf(b, lineEnd)
                if (pos < segEnd) {
                    val col = (pos - lineStart).coerceAtLeast(0)
                    val span = SpanFactory.obtain(col, TextStyle.makeStyle(MtSoraLanguage.colorId(token.scope)))
                    mutable[line].add(span)
                }
                pos = segEnd + 1
                line++
            }
        }

        val defaultStyle = TextStyle.makeStyle(EditorColorScheme.TEXT_NORMAL)
        lines = mutable.map { list ->
            list.sortBy { it.column }
            if (list.isEmpty() || list.first().column != 0) {
                val out = ArrayList<Span>(list.size + 1)
                out.add(SpanFactory.obtain(0, defaultStyle))
                out.addAll(list)
                out
            } else {
                list
            }
        }
    }

    private fun lineOf(starts: IntArray, offset: Int): Int {
        var lo = 0
        var hi = starts.lastIndex
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (starts[mid] <= offset) lo = mid else hi = mid - 1
        }
        return lo
    }

    override fun adjustOnInsert(start: CharPosition, end: CharPosition) = Unit
    override fun adjustOnDelete(start: CharPosition, end: CharPosition) = Unit
    override fun supportsModify(): Boolean = false

    override fun modify(): Spans.Modifier {
        throw UnsupportedOperationException("TokenSpans is read-only")
    }

    override fun getLineCount(): Int = lines.size

    override fun read(): Spans.Reader = object : Spans.Reader {
        private var line = 0

        override fun moveToLine(line: Int) {
            this.line = line
        }

        override fun getSpanCount(): Int = getSpansOnLine(line).size

        override fun getSpanAt(index: Int): Span = getSpansOnLine(line)[index]

        override fun getSpansOnLine(line: Int): List<Span> {
            if (lines.isEmpty()) return listOf(SpanFactory.obtain(0, TextStyle.makeStyle(EditorColorScheme.TEXT_NORMAL)))
            return lines[line.coerceIn(0, lines.lastIndex)]
        }
    }
}
