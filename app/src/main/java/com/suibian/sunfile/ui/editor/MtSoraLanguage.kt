package com.suibian.sunfile.ui.editor

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import io.github.rosemoe.sora.lang.EmptyLanguage
import io.github.rosemoe.sora.lang.analysis.AnalyzeManager
import io.github.rosemoe.sora.lang.analysis.StyleReceiver
import io.github.rosemoe.sora.lang.brackets.OnlineBracketsMatcher
import io.github.rosemoe.sora.lang.completion.CompletionItemKind
import io.github.rosemoe.sora.lang.completion.CompletionPublisher
import io.github.rosemoe.sora.lang.completion.SimpleCompletionItem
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
    private val plugin: SyntaxPlugin?,
    private val fallback: Map<String, Color>,
    private val lang: Lang = Lang.PLAIN
) : EmptyLanguage() {
    // 样式由 SoraCodeEditorView 手动写入 Styles，避免分析线程生命周期/覆盖问题
    private val manager = MtAnalyzeManager(plugin)
    private val symbolPairs = SymbolPairMatch().apply {
        putPair("(", SymbolPairMatch.SymbolPair("(", ")"))
        putPair("[", SymbolPairMatch.SymbolPair("[", "]"))
        putPair("{", SymbolPairMatch.SymbolPair("{", "}"))
        putPair("<", SymbolPairMatch.SymbolPair("<", ">"))
        putPair("\"", SymbolPairMatch.SymbolPair("\"", "\""))
        putPair("'", SymbolPairMatch.SymbolPair("'", "'"))
        putPair("`", SymbolPairMatch.SymbolPair("`", "`"))
    }

    override fun getAnalyzeManager(): AnalyzeManager = manager

    override fun useTab(): Boolean = true

    override fun getIndentAdvance(content: ContentReference, line: Int, column: Int): Int {
        val text = runCatching { content.getLine(line) }.getOrNull() ?: return 0
        val upto = column.coerceIn(0, text.length)
        var cols = 0
        var i = 0
        while (i < upto && (text[i] == ' ' || text[i] == '\t')) {
            cols += if (text[i] == '\t') 4 else 1
            i++
        }
        val trimmed = text.substring(0, upto).trimEnd()
        if (trimmed.endsWith("{") || trimmed.endsWith("[") || trimmed.endsWith("(")) {
            cols += 4
        } else if (trimmed.startsWith("}") || trimmed.startsWith("]") || trimmed.startsWith(")")) {
            cols = (cols - 4).coerceAtLeast(0)
        }
        return cols
    }

    override fun getSymbolPairs(): SymbolPairMatch = symbolPairs

    override fun requireAutoComplete(
        content: ContentReference,
        position: CharPosition,
        publisher: CompletionPublisher,
        extraArguments: Bundle
    ) {
        val doc = runCatching { content.toString() }.getOrNull() ?: return
        if (doc.length > 300_000) return
        val result = runCatching {
            CompletionEngine.suggest(lang, doc, position.index, limit = 8)
        }.getOrNull() ?: return
        if (result.items.isEmpty()) return
        for (item in result.items) {
            val commit = item.snippetBody?.let { body ->
                runCatching { CompletionEngine.expandSnippet(body).text }.getOrNull() ?: item.insert
            } ?: item.insert
            val soraItem = SimpleCompletionItem(
                item.label,
                item.detail,
                result.typed.length,
                commit
            )
            soraItem.kind = when (item.kind) {
                CompletionKind.KEYWORD -> CompletionItemKind.Keyword
                CompletionKind.SNIPPET -> CompletionItemKind.Snippet
                CompletionKind.SYMBOL -> CompletionItemKind.Function
                CompletionKind.MEMBER -> CompletionItemKind.Method
                CompletionKind.TYPE -> CompletionItemKind.Class
                CompletionKind.PATH -> CompletionItemKind.File
                else -> CompletionItemKind.Identifier
            }
            publisher.addItem(soraItem)
        }
        runCatching { publisher.updateList() }
    }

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

private class MtAnalyzeManager(private val plugin: SyntaxPlugin?) : AnalyzeManager {
    private var receiver: StyleReceiver? = null
    private var contentRef: ContentReference? = null
    private val generation = java.util.concurrent.atomic.AtomicLong()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val highlighter = plugin?.let { IncrementalHighlighter(it) }
    @Volatile
    private var destroyed = false
    private val executor = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "MtSoraAnalyze").apply { isDaemon = true }
    }
    private val bracketsProvider = OnlineBracketsMatcher(
        charArrayOf('(', ')', '[', ']', '{', '}', '<', '>'), 200_000
    )
    private val analyzeRunnable = Runnable { startAnalyze() }

    private fun sendBrackets() {
        receiver?.updateBracketProvider(this, bracketsProvider)
    }

    private fun requestAnalysis(immediate: Boolean) {
        generation.incrementAndGet()
        mainHandler.removeCallbacks(analyzeRunnable)
        if (destroyed || plugin == null) return
        mainHandler.postDelayed(analyzeRunnable, if (immediate) 0L else DEBOUNCE_MS)
    }

    private fun startAnalyze() {
        val p = plugin ?: return
        val ref = contentRef ?: return
        if (destroyed) return
        val gen = generation.get()
        executor.execute {
            if (destroyed || gen != generation.get()) return@execute
            val raw = runCatching { ref.toString() }.getOrNull() ?: return@execute
            if (gen != generation.get()) return@execute
            val tokens = runCatching { highlighter?.tokenize(raw) }.getOrNull()
            if (gen != generation.get()) return@execute
            val styles = runCatching { buildMtSoraStyles(raw, p, tokens) }.getOrNull() ?: return@execute
            if (!destroyed && gen == generation.get()) receiver?.setStyles(this, styles)
        }
    }

    override fun setReceiver(receiver: StyleReceiver?) {
        this.receiver = receiver
        sendBrackets()
    }

    override fun reset(content: ContentReference, extraArguments: Bundle) {
        contentRef = content
        sendBrackets()
        requestAnalysis(immediate = true)
    }

    override fun insert(start: CharPosition, end: CharPosition, insertedContent: CharSequence) =
        requestAnalysis(immediate = false)

    override fun delete(start: CharPosition, end: CharPosition, deletedContent: CharSequence) =
        requestAnalysis(immediate = false)

    override fun rerun() = requestAnalysis(immediate = true)

    override fun destroy() {
        destroyed = true
        generation.incrementAndGet()
        mainHandler.removeCallbacks(analyzeRunnable)
        receiver = null
        contentRef = null
        runCatching { executor.shutdownNow() }
    }

    companion object {
        private const val DEBOUNCE_MS = 140L
    }
}

/** 供分析线程与 JVM 测试共用：MT token -> Sora Styles / 缩进块。 */
internal fun buildMtSoraStyles(
    raw: String,
    plugin: SyntaxPlugin,
    cachedTokens: List<SyntaxToken>? = null
): Styles {
    if (raw.length > 600_000) return Styles()
    var maxLine = 0
    var cur = 0
    var lines = 1
    for (c in raw) {
        if (c == '\n') {
            if (cur > maxLine) maxLine = cur
            cur = 0
            lines++
            if (lines > 30_000) return Styles()
        } else {
            cur++
        }
    }
    if (cur > maxLine) maxLine = cur
    if (maxLine > 20_000) return Styles()
    val tokens = cachedTokens ?: runCatching { SyntaxTokenizer.tokenize(raw, plugin) }.getOrDefault(emptyList())
    val spans = TokenSpans(raw, tokens)
    val styles = Styles(spans)
    styles.indentCountMode = true
    val folds = runCatching {
        val custom = computeFoldRegions(
            raw,
            plugin.lineComment,
            plugin.blockStart,
            plugin.blockEnd,
            plugin.foldStart,
            plugin.foldEnd
        )
        val brackets = computeBracketRegions(
            raw,
            plugin.lineComment,
            plugin.blockStart,
            plugin.blockEnd
        )
        val seen = HashSet<Long>(custom.size + brackets.size)
        val merged = ArrayList<FoldRegion>(custom.size + brackets.size)
        for (r in custom + brackets) {
            val key = (r.startLine.toLong() shl 32) or (r.endLine.toLong() and 0xFFFFFFFFL)
            if (seen.add(key)) merged.add(r)
        }
        merged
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
        val block = CodeBlock()
        block.startLine = region.startLine
        // 参考线从块首行第一个字母所在列开始
        block.startColumn = indentColumns(region.startLine)
        block.endLine = region.endLine
        block.endColumn = indentColumns(region.endLine)
        block.toBottomOfEndLine = false
        styles.addCodeBlock(block)
    }
    runCatching { styles.blocks.sortWith(CodeBlock.COMPARATOR_END) }
    return styles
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
    tokens: List<SyntaxToken>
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
