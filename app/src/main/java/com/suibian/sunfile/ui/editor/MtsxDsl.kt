package com.suibian.sunfile.ui.editor

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import java.util.regex.Pattern
import org.json.JSONArray
import org.json.JSONObject

data class SyntaxPlugin(
    val id: String, val name: String, val extensions: List<String>,
    val keywords: Set<String>, val lineComment: String?, val blockStart: String?,
    val blockEnd: String?, val caseInsensitive: Boolean,
    val patterns: List<SyntaxPattern> = emptyList(),
    val defines: Map<String, List<SyntaxPattern>> = emptyMap(),
    val colorMap: Map<String, Int> = emptyMap()
)

data class SyntaxPattern(
    val match: String? = null, val start: String? = null, val end: String? = null,
    val scope: String = "", val builtin: String? = null, val include: String? = null,
    val contains: List<SyntaxPattern> = emptyList(),
    val group: String? = null,
    val number: Boolean = false,
    val keywords: List<String>? = null,
    val childrenStyle: String? = null,
    val mustMatchEnd: Boolean = false,
    val priority: Int = 0
)

/** UTF-16 偏移，左闭右开，与 Compose 一致。 */
data class SyntaxToken(val start: Int, val end: Int, val scope: String)

object SyntaxBuiltin {
    val JAVA_QUOTED_STRING = SyntaxPattern(match = """"(?:\\.|[^"\\\r\n])*"|'(?:\\.|[^'\\\r\n])*'""", scope = "string")
    val JAVA_NUMBER = SyntaxPattern(match = """(?i)(?<![\w.])(?:0x[\da-f][\da-f_]*|0b[01][01_]*|(?:\d[\d_]*(?:\.[\d_]*)?|\.\d+)(?:e[+-]?[\d_]+)?)[lfd]?(?!\w)""", scope = "number")
    private val rules = mapOf("JAVA_QUOTED_STRING" to JAVA_QUOTED_STRING, "JAVA_NUMBER" to JAVA_NUMBER)
    operator fun get(name: String) = rules[name.trim('#').removePrefix("__BUILTIN__")]
}

private const val MAX_DEPTH = 32
private const val MAX_CHUNK = 8192
private const val PKG_SCAN_LIMIT = 40_000
private const val MAX_HIGHLIGHT_LENGTH = 2_000_000
private const val MAX_LINE_LENGTH = 20_000
private const val MERGE_BATCH = 120

private val NUMBER_REGEX =
    """(?i)(?<![\w.])(?:0x[\da-f][\da-f_]*|0b[01][01_]*|(?:\d[\d_]*(?:\.[\d_]*)?|\.\d+)(?:e[+-]?[\d_]+)?)[lfd]?(?!\w)"""

private val tokenPool = Executors.newFixedThreadPool(2)
private val pluginPool = Executors.newFixedThreadPool(2)
private fun onMain() = Looper.myLooper() == Looper.getMainLooper()

/** 只拦真正危险的嵌套量词，不再误杀 *? / +? 非贪婪写法 */
private fun safePattern(src: String, flags: Int = 0): Pattern? {
    if (src.length > 4000) return null
    val bad = Regex("""\((?:[^()]|\([^()]*\))*[+*]\)[+*]""")
    if (bad.containsMatchIn(src)) return null
    return runCatching { Pattern.compile(src, flags) }.getOrNull()
}

private fun JSONObject.str(key: String) = (opt(key) as? String)?.takeIf { it.isNotBlank() }
private fun items(v: Any?): List<Any> = when (v) {
    is JSONArray -> (0 until v.length()).mapNotNull { v.opt(it) }
    null, JSONObject.NULL -> emptyList()
    else -> listOf(v)
}

// MT is a data DSL, not JavaScript. Parse without executing plugin code.
fun parseFromMtsx(raw: String): SyntaxPlugin? {
    if (onMain()) return null
    return MtsxDsl.parse(raw)
}

fun parseFromMtsxAsync(raw: String, done: (SyntaxPlugin?) -> Unit) {
    pluginPool.execute {
        val result = parseFromMtsx(raw)
        Handler(Looper.getMainLooper()).post { done(result) }
    }
}

/** 首字符分桶的关键词查表；O(1) 命中，忽略大小写时统一小写。 */
class KeywordLookup(words: Collection<String>, private val ignoreCase: Boolean) {
    private val buckets: Map<Char, Set<String>>
    init {
        val map = HashMap<Char, MutableSet<String>>()
        for (w in words) {
            val key = if (ignoreCase) w.lowercase() else w
            if (key.isNotEmpty()) map.getOrPut(key[0]) { HashSet() }.add(key)
        }
        buckets = map
    }
    fun contains(word: String): Boolean {
        if (word.isEmpty()) return false
        val key = if (ignoreCase) word.lowercase() else word
        return buckets[key[0]]?.contains(key) == true
    }
}

private val DUMMY_PATTERN = Pattern.compile("(?!)")

object SyntaxTokenizer {
    data class Rule(
        val open: Pattern, val close: Pattern?, val scope: String,
        val children: List<SyntaxPattern>, val single: Boolean,
        val shield: Boolean = scope.substringBefore('.').lowercase() in setOf("comment", "string"),
        val priority: Int = 0,
        val keywords: KeywordLookup? = null
    )

    /** 单行 plain 规则的分批合并结果；每个 batch 用外层捕获组编号映射回 Rule。 */
    private data class MergedBatch(val pattern: Pattern, val groupToRule: Map<Int, Rule>)

    private data class RuleSet(
        val blocks: List<Rule>,           // !single 或带 children 的块规则，逐条匹配
        val shieldSingles: List<Rule>,    // single && shield，逐条匹配
        val keywordRules: List<Rule>,     // keywordsToRegex 查表规则
        val mergedPlain: List<MergedBatch>, // single && children.isEmpty() && !shield 的合并批
        val plainSingles: List<Rule>      // 带 children 或未能合并的单行规则，逐条兜底
    )

    private val cacheLock = Any()
    private val ruleCache = java.util.WeakHashMap<SyntaxPlugin, MutableMap<Int, RuleSet>>()

    private fun rulesOf(plugin: SyntaxPlugin, flags: Int): RuleSet {
        synchronized(cacheLock) {
            ruleCache[plugin]?.get(flags)?.let { return it }
        }
        val built = buildRules(plugin, flags)
        synchronized(cacheLock) {
            ruleCache.getOrPut(plugin) { HashMap() }[flags] = built
            if (ruleCache.size > 24) ruleCache.clear()
        }
        return built
    }

    private fun buildRules(plugin: SyntaxPlugin, flags: Int): RuleSet {
        fun expand(patterns: List<SyntaxPattern>, path: MutableSet<String>, depth: Int, budget: IntArray): List<Rule> {
            if (depth > MAX_DEPTH || budget[0] <= 0) return emptyList()
            val result = ArrayList<Rule>()
            for (x in patterns) {
                if (--budget[0] < 0) break

                // keywordsToRegex：DSL 已提取词表，走 O(1) 查表，不再用正则
                if (x.keywords != null && x.keywords.isNotEmpty()) {
                    val lookup = KeywordLookup(x.keywords, plugin.caseInsensitive)
                    result.add(Rule(DUMMY_PATTERN, null, x.scope.ifBlank { "keyword" }, emptyList(), true, false, x.priority, lookup))
                    continue
                }

                // number 匹配器：优先用 DSL 已生成的精确正则，缺失时回退内置数字正则
                if (x.number || x.builtin == "JAVA_NUMBER" || x.builtin == "number") {
                    val src = x.match ?: NUMBER_REGEX
                    val re = safePattern(src, flags) ?: continue
                    result.add(Rule(re, null, x.scope.ifBlank { "number" }, emptyList(), true, false, x.priority))
                    continue
                }

                // group 匹配器：展开组内规则或引用 defines
                if (x.group != null) {
                    val key = x.group
                    val nested = plugin.defines[key] ?: x.contains
                    if (nested.isNotEmpty() && key !in path) {
                        path.add(key)
                        result.addAll(expand(nested, path, depth + 1, budget))
                        path.remove(key)
                    } else if (x.contains.isNotEmpty()) {
                        result.addAll(expand(x.contains, path, depth + 1, budget))
                    }
                    continue
                }

                if (x.builtin != null || x.include != null) {
                    val name = x.builtin ?: x.include
                    if (name != null) {
                        val key = if (name in plugin.defines) name else name.removePrefix("#")
                        if (key !in path) {
                            path.add(key)
                            result.addAll(expand(plugin.defines[key].orEmpty(), path, depth + 1, budget))
                            path.remove(key)
                        }
                        continue
                    }
                }

                val single = x.match != null
                val open = x.match ?: x.start
                if (open.isNullOrEmpty()) {
                    if (x.contains.isNotEmpty()) result.addAll(expand(x.contains, path, depth + 1, budget))
                    continue
                }
                val openRe = safePattern(open, flags) ?: continue
                val endSrc = if (single) null else x.end
                val closeRe = if (single) null else safePattern(endSrc ?: continue, flags) ?: continue
                result.add(
                    Rule(
                        openRe, closeRe, x.scope.ifBlank { "text" }, x.contains, single,
                        x.scope.substringBefore('.').lowercase() in setOf("comment", "string"),
                        x.priority
                    )
                )
            }
            return result
        }
        val root = ArrayList<Rule>()
        val budget = intArrayOf(4096)
        plugin.blockStart?.takeIf { it.isNotEmpty() }?.let { bs ->
            plugin.blockEnd?.takeIf { it.isNotEmpty() }?.let { be ->
                val open = safePattern(Pattern.quote(bs))
                val close = safePattern(Pattern.quote(be))
                if (open != null && close != null) root.add(Rule(open, close, "comment", emptyList(), false, true, 100))
            }
        }
        plugin.lineComment?.takeIf { it.isNotEmpty() }?.let { lc ->
            runCatching { Pattern.compile(Pattern.quote(lc) + "[^\r\n]*") }.getOrNull()?.let {
                root.add(Rule(it, null, "comment", emptyList(), true, true, 100))
            }
        }
        root.addAll(expand(plugin.patterns, hashSetOf(), 0, budget))

        val blocks = ArrayList<Rule>()
        val shieldSingles = ArrayList<Rule>()
        val keywordRules = ArrayList<Rule>()
        val plainSingles = ArrayList<Rule>()
        for (r in root) {
            when {
                r.keywords != null -> keywordRules.add(r)
                !r.single -> blocks.add(r)
                r.shield -> shieldSingles.add(r)
                else -> plainSingles.add(r)
            }
        }
        val mergeable = plainSingles.filter { it.children.isEmpty() }
        val unmerged = ArrayList(plainSingles.filter { it.children.isNotEmpty() })
        val (merged, leftovers) = mergeSingles(mergeable, flags)
        unmerged.addAll(leftovers)
        return RuleSet(blocks, shieldSingles, keywordRules, merged, unmerged)
    }

    /**
     * 只合并 single && children.isEmpty() && !shield 的规则。
     * 按优先级降序排列，每 MERGE_BATCH 条一批；命名组/超长规则跳过，退回逐条。
     */
    private fun mergeSingles(rules: List<Rule>, flags: Int): Pair<List<MergedBatch>, List<Rule>> {
        val out = ArrayList<MergedBatch>()
        val leftovers = ArrayList<Rule>()
        val eligible = ArrayList<Rule>()
        for (r in rules) {
            val src = r.open.pattern()
            if (src.length > 2000 || src.contains("(?<") || src.contains("(?'")) leftovers.add(r)
            else eligible.add(r)
        }
        val sorted = eligible.sortedWith(compareByDescending<Rule> { it.priority }.thenBy { it.open.pattern().length })
        var i = 0
        while (i < sorted.size) {
            val sb = StringBuilder("(?:")
            val groupToRule = LinkedHashMap<Int, Rule>()
            var groupIndex = 1
            var count = 0
            var first = true
            while (i < sorted.size && count < MERGE_BATCH) {
                val r = sorted[i]
                val src = r.open.pattern()
                val inner = r.open.matcher("").groupCount()
                if (!first) sb.append('|')
                first = false
                sb.append('(').append(src).append(')')
                groupToRule[groupIndex] = r
                groupIndex += 1 + inner
                count++
                i++
            }
            sb.append(')')
            val p = runCatching { Pattern.compile(sb.toString(), flags) }.getOrNull()
            if (p != null) out.add(MergedBatch(p, groupToRule))
            else leftovers.addAll(groupToRule.values)
        }
        return out to leftovers
    }

    data class PieceState(var quote: Char? = null, var blockCommentRule: Rule? = null) {
        fun key(): String {
            val r = blockCommentRule ?: return "${quote ?: ""}|"
            return "${quote ?: ""}|${r.scope}|${r.open.pattern()}|${r.close?.pattern() ?: ""}"
        }
        fun copy() = PieceState(quote, blockCommentRule)
    }

    private data class ScanState(
        var quote: Char? = null,
        var blockCommentRule: Rule? = null
    )

    fun tokenize(text: String, plugin: SyntaxPlugin, initial: PieceState = PieceState()): List<SyntaxToken> {
        if (onMain()) return emptyList()
        return runCatching {
            val flags = Pattern.MULTILINE or if (plugin.caseInsensitive) (Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE) else 0
            val ruleSet = rulesOf(plugin, flags)
            val globalKeywords = if (plugin.keywords.isEmpty()) null else KeywordLookup(plugin.keywords, plugin.caseInsensitive)
            val word = Pattern.compile("[\\p{L}\\p{N}_]+")
            val tokens = ArrayList<SyntaxToken>()
            val state = ScanState(initial.quote, initial.blockCommentRule)
            var lineStart = 0
            while (lineStart <= text.length) {
                val nl = text.indexOf('\n', lineStart)
                val lineEnd = if (nl < 0) text.length else nl
                scanRange(text, lineStart, lineEnd, ruleSet, globalKeywords, word, tokens, state, 0)
                if (nl < 0) break
                lineStart = nl + 1
            }
            initial.quote = state.quote
            initial.blockCommentRule = state.blockCommentRule
            tokens.filter { it.start >= 0 && it.start < it.end && it.end <= text.length }.sortedBy { it.start }
        }.getOrElse { emptyList() }
    }

    private fun scanRange(
        text: String, lo: Int, hi: Int, ruleSet: RuleSet, globalKeywords: KeywordLookup?,
        word: Pattern, out: MutableList<SyntaxToken>, state: ScanState, depth: Int
    ) {
        if (lo >= hi || depth > MAX_DEPTH) return
        var pos = lo
        val carried = state.blockCommentRule
        if (carried != null) {
            val close = carried.close
            if (close == null) {
                state.blockCommentRule = null
            } else {
                val m = close.matcher(text).region(pos, hi).useAnchoringBounds(false)
                if (m.find()) {
                    val stop = m.end()
                    out.add(SyntaxToken(pos, stop, carried.scope))
                    state.blockCommentRule = null
                    pos = stop
                } else {
                    out.add(SyntaxToken(pos, hi, carried.scope))
                    return
                }
            }
        }
        val q = state.quote
        if (q != null) {
            var i = pos
            var closed = false
            while (i < hi) {
                val c = text[i]
                if (c == '\\') { i += 2; continue }
                if (c == q) { i++; closed = true; break }
                i++
            }
            val stop = minOf(i, hi)
            if (stop > pos) out.add(SyntaxToken(pos, stop, "string"))
            if (closed) state.quote = null
            pos = stop
        }
        while (pos < hi) {
            var best: Rule? = null
            var bestStart = hi
            var bestEnd = hi
            var shieldStart = hi

            // 1) 块规则（start-end 或带 children），逐条匹配
            for (r in ruleSet.blocks) {
                val m = r.open.matcher(text).region(pos, hi).useAnchoringBounds(false)
                if (!m.find()) continue
                val a = m.start(); val b = m.end()
                if (b <= a) continue
                if (r.shield) { if (a < shieldStart) shieldStart = a }
                if (!r.shield && shieldStart <= a) continue
                val cur = best
                if (a < bestStart || (a == bestStart && cur != null && r.priority > cur.priority)) {
                    best = r; bestStart = a; bestEnd = b
                }
                if (bestStart == pos) break
            }
            // 2) shield 单行（注释、字符串），逐条匹配
            if (bestStart != pos) {
                for (r in ruleSet.shieldSingles) {
                    val m = r.open.matcher(text).region(pos, hi).useAnchoringBounds(false)
                    if (!m.find()) continue
                    val a = m.start(); val b = m.end()
                    if (b <= a) continue
                    if (a < shieldStart) shieldStart = a
                    val cur = best
                    if (a < bestStart || (a == bestStart && cur != null && r.priority > cur.priority)) {
                        best = r; bestStart = a; bestEnd = b
                    }
                    if (bestStart == pos) break
                }
            }
            // 3) 合并的单行 plain 规则
            if (bestStart != pos && shieldStart > pos) {
                for (batch in ruleSet.mergedPlain) {
                    val m = batch.pattern.matcher(text).region(pos, hi).useAnchoringBounds(false)
                    if (!m.find()) continue
                    var br: Rule? = null
                    var bStart = hi
                    var bEnd = hi
                    for ((g, r) in batch.groupToRule) {
                        val gs = m.start(g)
                        if (gs < 0) continue
                        val ge = m.end(g)
                        if (gs >= shieldStart) continue
                        if (gs < bStart || (gs == bStart && br != null && r.priority > br.priority)) {
                            br = r; bStart = gs; bEnd = ge
                        }
                    }
                    val rr = br
                    if (rr != null) {
                        val a = bStart; val b = bEnd
                        if (b > a) {
                            val cur = best
                            if (a < bestStart || (a == bestStart && cur != null && rr.priority > cur.priority)) {
                                best = rr; bestStart = a; bestEnd = b
                            }
                        }
                    }
                    if (bestStart == pos) break
                }
            }
            // 4) 带 children 或未能合并的单行规则，逐条兜底
            if (bestStart != pos) {
                for (r in ruleSet.plainSingles) {
                    val m = r.open.matcher(text).region(pos, hi).useAnchoringBounds(false)
                    if (!m.find()) continue
                    val a = m.start(); val b = m.end()
                    if (b <= a) continue
                    if (shieldStart <= a) continue
                    val cur = best
                    if (a < bestStart || (a == bestStart && cur != null && r.priority > cur.priority)) {
                        best = r; bestStart = a; bestEnd = b
                    }
                    if (bestStart == pos) break
                }
            }
            // 5) keywordsToRegex 查表规则
            if (bestStart != pos && shieldStart > pos) {
                for (r in ruleSet.keywordRules) {
                    val lookup = r.keywords ?: continue
                    val m = word.matcher(text).region(pos, hi)
                    while (m.find()) {
                        if (lookup.contains(m.group())) {
                            val a = m.start(); val b = m.end()
                            if (a < shieldStart) {
                                val cur = best
                                if (a < bestStart || (a == bestStart && cur != null && r.priority > cur.priority)) {
                                    best = r; bestStart = a; bestEnd = b
                                }
                            }
                            break
                        }
                    }
                    if (bestStart == pos) break
                }
            }
            // 6) 全局 keywords 补充（SyntaxPlugin.keywords，目前 DSL 不设置，保留兼容）
            if (depth == 0 && globalKeywords != null) {
                val stop = if (best == null) hi else minOf(bestStart, shieldStart)
                if (stop > pos) {
                    val m = word.matcher(text).region(pos, stop)
                    while (m.find()) {
                        if (globalKeywords.contains(m.group())) {
                            out.add(SyntaxToken(m.start(), m.end(), "keyword"))
                        }
                    }
                }
            }
            val chosen = best ?: break
            if (!chosen.shield && bestEnd > shieldStart) bestEnd = shieldStart
            if (bestStart < pos || bestStart >= bestEnd || bestEnd > hi) break
            var end = bestEnd
            var innerEnd = end
            var quoteChar: Char? = null
            val bestClose = chosen.close
            if (bestClose != null) {
                val m = bestClose.matcher(text).region(bestEnd, hi).useAnchoringBounds(false)
                if (m.find()) { innerEnd = m.start(); end = m.end() }
                else {
                    innerEnd = hi; end = hi
                    state.blockCommentRule = chosen
                }
            } else if (chosen.single) {
                quoteChar = when {
                    chosen.open.pattern().contains("\"") -> '"'
                    chosen.open.pattern().contains("'") -> '\''
                    else -> null
                }
            }
            out.add(SyntaxToken(bestStart, end, chosen.scope))
            if (quoteChar != null) {
                state.quote = if (text.substring(bestStart, end).count { it == quoteChar } % 2 == 1) quoteChar else null
            }
            if (chosen.children.isNotEmpty() && bestEnd < innerEnd && depth < MAX_DEPTH) {
                scanRange(text, bestEnd, innerEnd, ruleSet, globalKeywords, word, out, state, depth + 1)
            }
            pos = end
        }
    }
}

private val syntaxPalette = mapOf(
    "keyword" to (0xff0033b3 to 0xffcc7832),
    "string" to (0xff067d17 to 0xff6a8759),
    "comment" to (0xff8c8c8c to 0xff808080),
    "number" to (0xff1750eb to 0xff6897bb),
    "constant" to (0xff1750eb to 0xff6897bb),
    "meta" to (0xff9e880d to 0xffbbb529),
    "error" to (0xffbe1534 to 0xffff8398),
    "invalid" to (0xffbe1534 to 0xffff8398),
    "id" to (0xff871094 to 0xff9876aa),
    "namespace" to (0xffc41a16 to 0xff9876aa),
    "package" to (0xffc41a16 to 0xff9876aa),
    "text" to (0xff202733 to 0xffe2e8f0)
)

private fun styleFor(plugin: SyntaxPlugin, fallback: Map<String, Color>, scope: String): SpanStyle {
    val key = scope.lowercase()
    val custom = runCatching { plugin.colorMap[key] ?: plugin.colorMap[scope] }.getOrNull()
    if (custom != null) return runCatching { SpanStyle(color = Color(custom)) }.getOrDefault(SpanStyle())
    val base = fallback[key]
        ?: key.substringBefore('.').let { fallback[it] }
        ?: syntaxPalette[key.substringBefore('.')]?.let { Color(it.first) }
        ?: fallback["text"]
        ?: Color.Black
    return SpanStyle(color = base)
}

fun renderSyntaxTokensV2(
    text: String, plugin: SyntaxPlugin, tokens: List<SyntaxToken>, fallback: Map<String, Color>
): AnnotatedString {
    val out = AnnotatedString.Builder(text)
    val cache = hashMapOf<String, SpanStyle>()
    fun style(scope: String) = cache.getOrPut(scope) { styleFor(plugin, fallback, scope) }
    if (text.isNotEmpty()) out.addStyle(style("text"), 0, text.length)
    for (t in tokens) {
        val a = t.start.coerceIn(0, text.length); val b = t.end.coerceIn(0, text.length)
        if (a < b) out.addStyle(style(t.scope), a, b)
    }
    return out.toAnnotatedString()
}

object SyntaxPlugins {
    private const val DIR = "plugins/syntax"
    private data class Index(val plugins: List<SyntaxPlugin>, val byExt: Map<String, SyntaxPlugin>, val byName: Map<String, String>, val constants: Map<String, Int>)
    @Volatile private var index: Index? = null
    @Volatile private var loadedRevision = 0
    private val ready = mutableStateOf(0L)
    private var loading = false
    private var repeatLoad = false
    private val lock = Any()

    private fun request(context: Context, force: Boolean) {
        val app = context.applicationContext ?: context
        synchronized(lock) {
            if (!force && index != null) return
            if (loading) { if (force) repeatLoad = true; return }
            loading = true
        }
        pluginPool.execute {
            do {
                runCatching { load(app) }.onSuccess { next ->
                    synchronized(lock) { index = next; loadedRevision++ }
                    Handler(Looper.getMainLooper()).post { ready.value += 1L }
                }
                val again = synchronized(lock) { val more = repeatLoad; repeatLoad = false; loading = more; more }
            } while (again)
        }
    }

    val revision: Long get() = ready.value
    val loadedVersion: Int get() = loadedRevision
    fun ensureLoaded(context: Context) = request(context, false)
    fun reload(context: Context) = request(context, true)
    fun all(): List<SyntaxPlugin> = index?.plugins.orEmpty()
    fun byId(id: String?): SyntaxPlugin? = index?.plugins?.firstOrNull { it.id == id }
    fun constants(name: String): Map<String, Int> = index?.constants ?: emptyMap()
    fun specFor(fileName: String): SyntaxPlugin? {
        val map = index?.byExt ?: return null
        var name = fileName.substringAfterLast('/').lowercase()
        while ('.' in name) {
            name = name.substringAfter('.')
            map[name]?.let { return it }
        }
        return null
    }
    fun userDir(context: Context): File {
        val base = context.getExternalFilesDir(null) ?: context.filesDir
        return File(base, DIR).apply { if (!exists()) mkdirs() }
    }
    fun parseFromMtsx(raw: String): SyntaxPlugin? = com.suibian.sunfile.ui.editor.parseFromMtsx(raw)
    private fun parseFile(name: String, read: () -> String): SyntaxPlugin? = runCatching {
        if (name.substringAfterLast('.', "").lowercase() != "mtsx") null else parseFromMtsx(read())
    }.getOrNull()

    private fun categoryOf(p: SyntaxPlugin): Int = when {
        p.id.contains("builtin", true) || p.id.contains("built", true) -> 0
        p.id.contains("color", true) || p.name.contains("color", true) -> 1
        else -> 2
    }

    private fun expandIncludes(p: SyntaxPlugin, all: List<SyntaxPlugin>): SyntaxPlugin {
        val defs = p.defines.toMutableMap()
        for (other in all) for ((k, v) in other.defines) if (k !in defs) defs[k] = v
        return p.copy(defines = defs)
    }

    private fun load(context: Context): Index {
        val result = linkedMapOf<String, SyntaxPlugin>()
        val constants = linkedMapOf<String, Int>()
        fun register(p: SyntaxPlugin?) {
            if (p == null) return
            if (p.id !in result) result[p.id] = p
            for ((k, v) in p.colorMap) if (k !in constants) constants[k] = v
        }
        val sources = ArrayList<Pair<String, () -> SyntaxPlugin?>>()
        runCatching {
            File(context.filesDir, "plugins").listFiles()?.sortedBy { it.name }?.forEach { dir ->
                runCatching { if (dir.isDirectory && !File(dir, ".disabled").exists()) collectPackage(dir, sources) }
            }
        }
        runCatching {
            context.assets.list(DIR)?.sorted()?.forEach { name ->
                sources.add(name to { parseFile(name) { context.assets.open("$DIR/$name").bufferedReader().use { it.readText() } } })
            }
        }
        val parsed = sources.mapNotNull { it.second() }
        val ordered = parsed.sortedWith(compareBy({ categoryOf(it) }, { it.id }))
        ordered.forEach { register(it) }
        ordered.forEach { p ->
            if (p.defines.isEmpty() && p.patterns.isEmpty()) return@forEach
            val expanded = expandIncludes(p, parsed)
            result[p.id] = expanded
        }
        val all = result.values.toList()
        val ext = linkedMapOf<String, SyntaxPlugin>()
        for (p in all) for (key in p.extensions) if (key !in ext) ext[key] = p
        return Index(all, ext, emptyMap(), constants)
    }

    private fun collectPackage(dir: File, out: MutableList<Pair<String, () -> SyntaxPlugin?>>) {
        val manifest = JSONObject(File(dir, "plugin.json").readText())
        val parentId = manifest.str("id") ?: dir.name
        val entries = items(manifest.opt("syntax"))
        entries.forEachIndexed { i, entry ->
            val obj = entry as? JSONObject
            val fileName = (entry as? String) ?: obj?.str("file") ?: obj?.str("path")
            val id = obj?.str("id") ?: if (entries.size == 1) parentId else "$parentId.$i"
            val name = obj?.str("name") ?: manifest.str("name") ?: id
            out.add("$parentId/$i" to {
                runCatching {
                    when {
                        fileName != null -> {
                            val file = File(dir, fileName).canonicalFile
                            require(file.path.startsWith(dir.canonicalPath + File.separator) && file.isFile)
                            parseFile(file.name) { file.readText() }
                        }
                        obj == null -> null
                        obj.str("source") != null -> {
                            val format = obj.str("format")?.lowercase()
                            if (format != "mtsx") null else parseFromMtsx(obj.getString("source"))
                        }
                        else -> null
                    }
                }.getOrNull()
            })
        }
    }
}

class CancellationToken {
    @Volatile private var cancelled = false
    fun isCancelled(): Boolean = cancelled
    fun cancel() { cancelled = true }
}

class IncrementalSyntaxTransformation(
    plugin: SyntaxPlugin,
    base: CodeColors
) : VisualTransformation {
    private val engine = IncrementalHighlighter(plugin)
    private val fallback = mapOf(
        "keyword" to base.keyword,
        "string" to base.string,
        "comment" to base.comment,
        "number" to base.number,
        "constant" to base.number,
        "annotation" to base.annotation,
        "meta" to base.annotation,
        "tag" to base.tag,
        "meta.tag" to base.tag,
        "function" to base.function,
        "support" to base.function,
        "type" to base.type,
        "storage" to base.keyword,
        "property" to base.property,
        "literal" to base.literal,
        "operator" to base.operator,
        "punctuation" to base.punctuation,
        "variable" to base.variable,
        "id" to base.variable,
        "heading" to base.heading,
        "link" to base.link,
        "namespace" to base.tag,
        "package" to base.tag,
        "module" to base.tag,
        "entity" to base.tag,
        "entity.name" to base.tag,
        "meta.package" to base.tag,
        "meta.import" to base.tag,
        "import" to base.keyword,
        "invalid" to Color(0xFFBE1534),
        "text" to if (base.keyword.luminance() > 0.5f) Color(0xFFE2E8F0) else Color(0xFF1F2328)
    )
    private val rendered = mutableStateOf<AnnotatedString?>(null)
    private val requested = AtomicReference<String?>(null)
    private val workerLock = Any()
    private var workerRunning = false
    private var activeToken: CancellationToken? = null

    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        val changed: Boolean
        synchronized(workerLock) {
            changed = requested.get() != raw
            if (changed) {
                requested.set(raw)
                activeToken?.cancel()
            }
        }
        if (changed && raw.isNotEmpty()) schedule()
        val out = rendered.value
        return TransformedText(if (out != null && out.text == raw) out else text, OffsetMapping.Identity)
    }

    private fun schedule() {
        synchronized(workerLock) {
            if (workerRunning) return
            workerRunning = true
        }
        tokenPool.execute {
            while (true) {
                val latest: String
                val live = CancellationToken()
                synchronized(workerLock) {
                    latest = requested.get() ?: ""
                    if (latest.isEmpty()) {
                        activeToken = null
                        workerRunning = false
                        return@execute
                    }
                    activeToken = live
                }
                val result = runCatching {
                    val tokens = engine.tokenize(latest, live)
                    if (live.isCancelled()) null
                    else renderSyntaxTokensV2(latest, engine.lastPlugin, tokens, fallback)
                }.getOrNull()
                val publish = synchronized(workerLock) {
                    if (activeToken === live) activeToken = null
                    if (!live.isCancelled() && requested.get() == latest && result != null) {
                        workerRunning = false
                        true
                    } else false
                }
                if (publish) {
                    Handler(Looper.getMainLooper()).post {
                        if (requested.get() == latest) { rendered.value = result; readyTick.onReady() }
                    }
                    return@execute
                }
            }
        }
    }
}

private object readyTick {
    val value = mutableStateOf(0L)
    fun onReady() { value.compilerStateUpdate() }
}

private fun androidx.compose.runtime.MutableState<Long>.compilerStateUpdate() {
    value = value + 1L
}

class IncrementalHighlighter(private val plugin: SyntaxPlugin) {
    val lastPlugin: SyntaxPlugin get() = plugin
    private var lastText: String = ""
    private var lastTokens: List<SyntaxToken> = emptyList()
    private var pieces: List<Triple<Int, Int, String>> = emptyList()
    private var pieceTokens: List<List<SyntaxToken>> = emptyList()
    private var pieceInState: List<String> = emptyList()
    private var pieceOutState: List<SyntaxTokenizer.PieceState> = emptyList()

    private val pkgImportRegex = Regex("""(?m)^\s*(package|import)\s+([A-Za-z0-9_.*]+)""")

    private fun augmentPackageImport(text: String, tokens: List<SyntaxToken>): List<SyntaxToken> {
        // 只扫文件头，避免大文件全量 findAll
        val scanLen = minOf(text.length, PKG_SCAN_LIMIT)
        val head = if (scanLen == text.length) text else text.substring(0, scanLen)
        val matches = pkgImportRegex.findAll(head).toList()
        if (matches.isEmpty()) return tokens
        val extra = ArrayList<SyntaxToken>()
        val ranges = ArrayList<IntRange>()
        for (m in matches) {
            val kwRange = m.groups[1]?.range ?: continue
            val pathRange = m.groups[2]?.range ?: continue
            val inCommentOrString = tokens.any {
                (it.scope.startsWith("comment") || it.scope.startsWith("string")) &&
                    it.start < pathRange.last + 1 && it.end > kwRange.first
            }
            if (inCommentOrString) continue
            extra.add(SyntaxToken(kwRange.first, kwRange.last + 1, "keyword"))
            extra.add(SyntaxToken(pathRange.first, pathRange.last + 1, "namespace"))
            ranges.add(kwRange.first until pathRange.last + 1)
        }
        if (extra.isEmpty()) return tokens
        val filtered = tokens.filter { t ->
            ranges.none { r -> t.start < r.last + 1 && t.end > r.first }
        }
        return (filtered + extra).sortedBy { it.start }
    }

    private fun hasLongLine(text: String): Boolean {
        var lineStart = 0
        while (lineStart < text.length) {
            val nl = text.indexOf('\n', lineStart)
            val lineEnd = if (nl < 0) text.length else nl
            if (lineEnd - lineStart > MAX_LINE_LENGTH) return true
            if (nl < 0) break
            lineStart = nl + 1
        }
        return false
    }

    fun tokenize(text: String, token: CancellationToken = CancellationToken()): List<SyntaxToken> {
        if (onMain() || text === lastText) return lastTokens
        if (token.isCancelled()) return lastTokens
        // 硬阈值或超长行：整体降级纯文本；普通大文件仍走 8K 分块增量高亮
        if (text.length > MAX_HIGHLIGHT_LENGTH || hasLongLine(text)) {
            lastText = text
            lastTokens = emptyList()
            pieces = emptyList()
            pieceTokens = emptyList()
            pieceInState = emptyList()
            pieceOutState = emptyList()
            return lastTokens
        }
        val nextPieces = splitPieces(text)
        val outTokens = ArrayList<SyntaxToken>()
        val outPieceTokens = ArrayList<List<SyntaxToken>>()
        val outIn = ArrayList<String>()
        val outOut = ArrayList<SyntaxTokenizer.PieceState>()
        var state = SyntaxTokenizer.PieceState()
        val oldIndex = HashMap<String, Int>()
        for (j in pieces.indices) {
            val p = pieces[j]
            oldIndex["${p.first}:${p.second - p.first}:${pieceInState[j]}"] = j
        }
        for (i in nextPieces.indices) {
            if (token.isCancelled()) return lastTokens
            val (start, end, part) = nextPieces[i]
            val inKey = state.key()
            outIn.add(inKey)
            val j = oldIndex["$start:${part.length}:$inKey"]
            if (j != null && pieces[j].third == part && lastText.regionMatches(start, part, 0, part.length)) {
                val cached = pieceTokens[j]
                outPieceTokens.add(cached)
                outTokens.addAll(cached)
                state = pieceOutState[j].copy()
                outOut.add(state.copy())
                continue
            }
            val local = SyntaxTokenizer.tokenize(part, plugin, state)
            val absolute = local.map { SyntaxToken(it.start + start, it.end + start, it.scope) }
            outPieceTokens.add(absolute)
            outTokens.addAll(absolute)
            outOut.add(state.copy())
        }
        if (token.isCancelled()) return lastTokens
        lastText = text
        val sorted = outTokens.filter { it.start >= 0 && it.start < it.end && it.end <= text.length }.sortedBy { it.start }
        lastTokens = augmentPackageImport(text, sorted)
        pieces = nextPieces
        pieceTokens = outPieceTokens
        pieceInState = outIn
        pieceOutState = outOut
        return lastTokens
    }

    private fun splitPieces(text: String): List<Triple<Int, Int, String>> {
        if (text.isEmpty()) return emptyList()
        val out = ArrayList<Triple<Int, Int, String>>()
        var at = 0
        while (at < text.length) {
            var end = minOf(text.length, at + MAX_CHUNK)
            if (end < text.length) {
                val nl = text.lastIndexOf('\n', end - 1)
                if (nl > at + MAX_CHUNK / 2) end = nl + 1
            }
            out.add(Triple(at, end, text.substring(at, end)))
            at = end
        }
        return out
    }
}

fun syntaxTokenTransformation(plugin: SyntaxPlugin, isDark: Boolean): VisualTransformation =
    IncrementalSyntaxTransformation(plugin, if (isDark) darkColors() else lightColors())

fun syntaxTokenTransformation(plugin: SyntaxPlugin, base: CodeColors): VisualTransformation =
    IncrementalSyntaxTransformation(plugin, base)

private fun lightColors(): CodeColors = CodeColors(
    keyword = Color(0xff0033b3),
    string = Color(0xff067d17),
    comment = Color(0xff8c8c8c),
    number = Color(0xff1750eb),
    annotation = Color(0xff9e880d),
    tag = Color(0xffc41a16),
    function = Color(0xff00627a),
    type = Color(0xffc41a16),
    property = Color(0xff871094),
    literal = Color(0xff1750eb),
    operator = Color(0xff8c8c8c),
    punctuation = Color(0xff8c8c8c),
    variable = Color(0xff871094),
    heading = Color(0xff0033b3),
    link = Color(0xff00627a)
)

private fun darkColors(): CodeColors = CodeColors(
    keyword = Color(0xffcc7832),
    string = Color(0xff6a8759),
    comment = Color(0xff808080),
    number = Color(0xff6897bb),
    annotation = Color(0xffbbb529),
    tag = Color(0xff9876aa),
    function = Color(0xffffc66d),
    type = Color(0xffa9b7c6),
    property = Color(0xff9876aa),
    literal = Color(0xff6897bb),
    operator = Color(0xffa9b7c6),
    punctuation = Color(0xffa9b7c6),
    variable = Color(0xff9876aa),
    heading = Color(0xffcc7832),
    link = Color(0xff287bde)
)
