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
    val captures: Map<Int, String> = emptyMap(),
    /** MT `group` matcher: a named define reference or an inline list of matchers. */
    val group: List<SyntaxPattern> = emptyList(),
    /** MT `number` matcher; match already carries the generated regex when available. */
    val number: Boolean = false,
    val mustMatchEnd: Boolean = false,
    val childrenStyle: String? = null,
    /** Words extracted from `keywordsToRegex`, matched with a hash lookup instead of a regex. */
    val keywords: Set<String> = emptySet()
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
private const val MAX_MERGED_RULES = 20
private const val MAX_TOKENS = 50_000
private const val PACKAGE_HEAD_CHARS = 32_000
private val tokenPool = Executors.newFixedThreadPool(2)
private val pluginPool = Executors.newFixedThreadPool(2)
private fun onMain() = Looper.myLooper() == Looper.getMainLooper()

/** 拒绝真正危险的嵌套量词，但允许 *? / +? 这类正常非贪婪写法 */
private fun safePattern(src: String, flags: Int = 0): Pattern? {
    if (src.length > 4000) return null
    val bad = Regex("""(?:\((?:[^()]|\([^()]*\))*\)|\.|\[[^]]*\])[+*](?:[+*]|\{\d*,?\d*\})""")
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
    val source = raw.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n')
    return MtsxDsl.parse(source)
}

fun parseFromMtsxAsync(raw: String, done: (SyntaxPlugin?) -> Unit) {
    pluginPool.execute {
        val result = parseFromMtsx(raw)
        Handler(Looper.getMainLooper()).post { done(result) }
    }
}

object SyntaxTokenizer {
    data class Rule(
        val open: Pattern, val close: Pattern?, val scope: String,
        val children: List<SyntaxPattern>, val single: Boolean,
        val shield: Boolean = scope.substringBefore('.').lowercase() in setOf("comment", "string"),
        val captures: Map<Int, String> = emptyMap(),
        val childrenStyle: String? = null,
        val mustMatchEnd: Boolean = false,
        val order: Int = 0
    )

    private val cacheLock = Any()
    private val ruleCache = java.util.WeakHashMap<SyntaxPlugin, MutableMap<Int, List<Rule>>>()

    private fun rulesOf(plugin: SyntaxPlugin, flags: Int): List<Rule> {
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

    private fun buildRules(plugin: SyntaxPlugin, flags: Int): List<Rule> {
        fun expand(patterns: List<SyntaxPattern>, path: MutableSet<String>, depth: Int, budget: IntArray): List<Rule> {
            if (depth > MAX_DEPTH || budget[0] <= 0) return emptyList()
            val result = ArrayList<Rule>()
            for (x in patterns) {
                if (--budget[0] < 0) break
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
                if (x.builtin != null || x.include != null) continue
                // `group` is a matcher collection, either an inline list or a named define
                // already expanded by MtsxDsl. Its members participate in this rule set.
                if (x.group.isNotEmpty()) {
                    result.addAll(expand(x.group, path, depth + 1, budget))
                    continue
                }
                // Top-level `keywordsToRegex` is served by KeywordLookup. Nested keyword
                // rules still need a regex because they only apply inside their container.
                if (x.keywords.isNotEmpty() && depth == 0) continue
                val single = x.match != null
                val open = x.match ?: (if (x.number) SyntaxBuiltin.JAVA_NUMBER.match else x.start)
                if (open.isNullOrEmpty()) {
                    result.addAll(expand(if (x.match != null) emptyList() else x.contains, path, depth + 1, budget))
                    continue
                }
                val openRe = safePattern(open, flags) ?: continue
                if (!single && x.end.isNullOrEmpty()) continue
                val closeRe = if (single) null else safePattern(x.end ?: "", flags) ?: continue
                val scope = x.scope.ifBlank { "text" }
                result.add(Rule(openRe, closeRe, scope, x.contains, single,
                    scope.substringBefore('.').lowercase() in setOf("comment", "string"),
                    x.captures, x.childrenStyle, x.mustMatchEnd))
            }
            return result
        }
        val root = ArrayList<Rule>()
        val budget = intArrayOf(4096)
        plugin.blockStart?.takeIf { it.isNotEmpty() }?.let { bs ->
            plugin.blockEnd?.takeIf { it.isNotEmpty() }?.let { be ->
                val open = safePattern(Pattern.quote(bs))
                val close = safePattern(Pattern.quote(be))
                if (open != null && close != null) root.add(Rule(open, close, "comment", emptyList(), false, true))
            }
        }
        plugin.lineComment?.takeIf { it.isNotEmpty() }?.let { lc ->
            runCatching { Pattern.compile(Pattern.quote(lc) + "[^\r\n]*") }.getOrNull()?.let {
                root.add(Rule(it, null, "comment", emptyList(), true, true))
            }
        }
        root.addAll(expand(plugin.patterns, hashSetOf(), 0, budget))
        val sorted = root.sortedBy { if (it.shield) 0 else 1 }
            .mapIndexed { i, r -> r.copy(order = i) }
        // Merge simple single-line rules that share a scope. This turns hundreds of
        // separate find() calls per token into a few alternating regexes. Rules with
        // captures, children, backreferences, inline flags, or named groups stay separate.
        val merged = ArrayList<Rule>()
        fun eligible(r: Rule) = !r.shield && r.single && r.close == null && r.children.isEmpty() &&
            r.captures.isEmpty() && r.childrenStyle == null && !r.mustMatchEnd && mergeable(r.open.pattern())
        var i = 0
        while (i < sorted.size) {
            val first = sorted[i]
            if (!eligible(first)) {
                merged.add(first)
                i++
                continue
            }
            val batch = ArrayList<Rule>()
            batch.add(first)
            var j = i + 1
            while (j < sorted.size && batch.size < MAX_MERGED_RULES && eligible(sorted[j]) &&
                sorted[j].scope == first.scope) {
                batch.add(sorted[j])
                j++
            }
            if (batch.size == 1) merged.add(first)
            else {
                val source = batch.joinToString("|") { "(?:" + it.open.pattern() + ")" }
                val pattern = safePattern(source, flags)
                if (pattern != null) merged.add(first.copy(open = pattern)) else merged.addAll(batch)
            }
            i = if (batch.size == 1) i + 1 else j
        }
        return merged
    }

    private fun mergeable(src: String): Boolean {
        if (src.length > 2000) return false
        if (src.contains("(?")) return false
        if (Regex("""\\[1-9]""").containsMatchIn(src)) return false
        if (src.contains("\\k<") || src.contains("\\G")) return false
        return true
    }

    data class PieceState(var quote: Char? = null, var blockCommentRule: Rule? = null, var blockCommentRuleId: Int = -1) {
        fun key() = "${quote ?: ""}|$blockCommentRuleId"
        fun copy() = PieceState(quote, blockCommentRule, blockCommentRuleId)
    }

    private data class ScanState(var quote: Char? = null, var blockCommentRuleId: Int = -1)

    private fun collectKeywordGroups(patterns: List<SyntaxPattern>, out: MutableList<Pair<Set<String>, String>>) {
        for (p in patterns) {
            if (p.keywords.isNotEmpty()) out.add(p.keywords to p.scope.ifBlank { "keyword" })
            if (p.group.isNotEmpty()) collectKeywordGroups(p.group, out)
        }
    }

    private class KeywordLookup(groups: List<Pair<Set<String>, String>>, private val ci: Boolean) {
        private val buckets = HashMap<Char, MutableList<Pair<String, String>>>()
        init {
            for ((words, scope) in groups) for (raw in words) {
                if (raw.isEmpty()) continue
                val word = if (ci) raw.lowercase() else raw
                val key = if (ci) word[0].lowercaseChar() else word[0]
                buckets.getOrPut(key) { ArrayList() }.add(word to scope)
            }
        }
        fun find(word: String): String? {
            if (word.isEmpty()) return null
            val w = if (ci) word.lowercase() else word
            val list = buckets[if (ci) w[0].lowercaseChar() else w[0]] ?: return null
            return list.firstOrNull { it.first == w }?.second
        }
    }

    fun tokenize(text: String, plugin: SyntaxPlugin, initial: PieceState = PieceState()): List<SyntaxToken> {
        if (onMain()) return emptyList()
        return runCatching {
            val flags = Pattern.MULTILINE or if (plugin.caseInsensitive) (Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE) else 0
            val rules = rulesOf(plugin, flags)
            val keywordGroups = ArrayList<Pair<Set<String>, String>>()
            for (k in plugin.keywords) keywordGroups.add(setOf(k) to "keyword")
            collectKeywordGroups(plugin.patterns, keywordGroups)
            val keywords = KeywordLookup(keywordGroups, plugin.caseInsensitive)
            val word = Pattern.compile("[\\p{L}\\p{N}_]+")
            val tokens = ArrayList<SyntaxToken>()
            val state = ScanState(initial.quote, initial.blockCommentRuleId)
            state.blockCommentRuleId = initial.blockCommentRuleId
            var lineStart = 0
            while (lineStart <= text.length) {
                val nl = text.indexOf('\n', lineStart)
                val lineEnd = if (nl < 0) text.length else nl
                val list = ArrayList<SyntaxToken>()
                scanRange(text, lineStart, lineEnd, rules, keywords, word, list, state, 0)
                tokens.addAll(list)
                if (nl < 0) break
                lineStart = nl + 1
            }
            initial.quote = state.quote
            initial.blockCommentRule = if (state.blockCommentRuleId >= 0) rules.getOrNull(state.blockCommentRuleId) else null
            initial.blockCommentRuleId = state.blockCommentRuleId
            val sorted = tokens.filter { it.start >= 0 && it.start < it.end && it.end <= text.length }.sortedBy { it.start }
            if (sorted.size <= MAX_TOKENS) sorted
            else sorted.filter { t ->
                val s = t.scope.lowercase()
                s.startsWith("comment") || s.startsWith("string") || s.startsWith("keyword")
            }
        }.getOrElse { emptyList() }
    }

    private fun scanRange(
        text: String, lo: Int, hi: Int, rules: List<Rule>, keywords: KeywordLookup,
        word: Pattern, out: MutableList<SyntaxToken>, state: ScanState, depth: Int
    ) {
        if (lo >= hi || depth > MAX_DEPTH) return
        var pos = lo
        val carried = if (state.blockCommentRuleId >= 0) rules.getOrNull(state.blockCommentRuleId) else null
        if (carried != null) {
            val close = carried.close
            if (close == null) {
                state.blockCommentRuleId = -1
            } else {
                val m = close.matcher(text).region(pos, hi).useAnchoringBounds(false)
                if (m.find()) {
                    val stop = m.end()
                    out.add(SyntaxToken(pos, stop, carried.scope))
                    state.blockCommentRuleId = -1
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
            var bestMatcher: java.util.regex.Matcher? = null
            var shieldStart = hi
            for (r in rules) {
                // Skip rules whose first match cannot beat a candidate already found. This
                // avoids scanning the rest of a long line for every rule after a match at pos.
                if (r.shield && shieldStart == pos && bestStart == pos) continue
                if (!r.shield && bestStart == pos && shieldStart == pos) continue
                val m = r.open.matcher(text).region(pos, hi).useAnchoringBounds(false)
                if (!m.find()) continue
                val a = m.start(); val b = m.end()
                if (b <= a) continue
                if (r.shield && a < shieldStart) shieldStart = a
                if (!r.shield && shieldStart <= a) continue
                if (a < bestStart || (a == bestStart && (best == null || r.order < best.order))) {
                    best = r; bestStart = a; bestEnd = b; bestMatcher = m
                }
                // At this position, shield rules sort first and the first matching rule
                // is sufficient; remaining rules cannot improve the earliest position.
                if (bestStart == pos && (best?.shield == true || shieldStart == pos)) break
            }
            if (depth == 0) {
                val stop = if (best == null) hi else minOf(bestStart, shieldStart)
                val m = word.matcher(text).region(pos, stop)
                while (m.find()) {
                    keywords.find(m.group())?.let { scope ->
                        out.add(SyntaxToken(m.start(), m.end(), scope))
                    }
                }
            }
            if (best == null) break
            if (!best.shield && bestEnd > shieldStart) bestEnd = shieldStart
            if (bestStart < pos || bestStart >= bestEnd || bestEnd > hi) break
            var end = bestEnd
            var innerEnd = end
            var quoteChar: Char? = null
            val bestClose = best.close
            if (bestClose != null) {
                val m = bestClose.matcher(text).region(bestEnd, hi).useAnchoringBounds(false)
                if (m.find()) { innerEnd = m.start(); end = m.end() }
                else if (best.mustMatchEnd) {
                    // MT mustMatchEnd rules fail to match instead of spanning to line end.
                    pos = bestStart + 1
                    continue
                } else {
                    innerEnd = hi; end = hi
                    state.blockCommentRuleId = rules.indexOf(best)
                }
            } else if (best.single) {
                quoteChar = when {
                    best.childrenStyle?.contains("string") == true -> '"'
                    best.scope.startsWith("string") && (best.open.pattern().contains("\"") || best.open.pattern().contains("'")) ->
                        if (best.open.pattern().contains("\"")) '"' else '\''
                    else -> null
                }
            }
            out.add(SyntaxToken(bestStart, end, best.scope))
            if (best.captures.isNotEmpty() && bestMatcher != null) {
                for ((group, capScope) in best.captures) {
                    if (group <= 0 || group > bestMatcher.groupCount()) continue
                    val cs = runCatching { bestMatcher.start(group) }.getOrDefault(-1)
                    val ce = runCatching { bestMatcher.end(group) }.getOrDefault(-1)
                    if (cs >= 0 && ce > cs) out.add(SyntaxToken(cs.coerceAtLeast(lo), ce.coerceAtMost(end), capScope))
                }
            }
            if (quoteChar != null) {
                state.quote = if (text.substring(bestStart, end).count { it == quoteChar } % 2 == 1) quoteChar else null
            }
            if (best.children.isNotEmpty() && bestEnd < innerEnd && depth < MAX_DEPTH)
                scanRange(text, bestEnd, innerEnd, rules, keywords, word, out, state, depth + 1)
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
    text: String, plugin: SyntaxPlugin, tokens: List<SyntaxToken>, fallback: Map<String, Color>,
    visible: IntRange? = null
): AnnotatedString {
    val out = AnnotatedString.Builder(text)
    val cache = hashMapOf<String, SpanStyle>()
    fun style(scope: String) = cache.getOrPut(scope) { styleFor(plugin, fallback, scope) }
    if (text.isNotEmpty()) out.addStyle(style("text"), 0, text.length)
    // Off-screen tokens keep the base style. Building a SpanStyle for every token in a
    // long page is expensive even though only a few dozen lines are visible at a time.
    // The full text is still returned, so OffsetMapping.Identity remains valid.
    val from = visible?.first?.coerceIn(0, text.length) ?: 0
    val to = visible?.last?.coerceIn(from, text.length) ?: text.length
    for (t in tokens) {
        if (visible != null && (t.end <= from || t.start >= to)) continue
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
        // includes may reference definitions from another engine; resolve aliases in a small pass.
        repeat(4) {
            var added = false
            for ((k, v) in defs.toList()) {
                for (x in v) {
                    val name = x.include ?: x.builtin ?: continue
                    val target = name.removePrefix("#")
                    if (target !in defs && target in otherDefs(all)) { defs[target] = otherDefs(all)[target]!!; added = true }
                }
            }
            if (!added) return@repeat
        }
        return p.copy(defines = defs)
    }
    private fun otherDefs(all: List<SyntaxPlugin>): Map<String, List<SyntaxPattern>> {
        val out = HashMap<String, List<SyntaxPattern>>()
        for (p in all) for ((k, v) in p.defines) if (k !in out) out[k] = v
        return out
    }

    private fun load(context: Context): Index {
        val result = linkedMapOf<String, SyntaxPlugin>()
        val constants = linkedMapOf<String, Int>()
        fun register(p: SyntaxPlugin?) {
            if (p == null) return
            // 重复 id 时保留后处理的定义，避免旧版资源覆盖用户自定义语法。
            result[p.id] = p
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
    private data class Request(val text: String, val start: Int, val end: Int)
    private val requested = AtomicReference<Request?>(null)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var pendingHighlight: Runnable? = null
    private var pendingText: String? = null
    private val workerLock = Any()
    private var workerRunning = false
    private var activeToken: CancellationToken? = null
    // Start with a bounded top-of-file viewport before Compose reports its first layout.
    @Volatile private var viewport: IntRange? = 0..4000

    /** Called by the editor while scrolling, with visible character offsets. */
    fun setViewport(startChar: Int, endChar: Int) {
        val next = if (endChar > startChar) (startChar.coerceAtLeast(0)..endChar.coerceAtLeast(startChar)) else null
        if (next == viewport) return
        viewport = next
        val ready = synchronized(workerLock) {
            activeToken?.cancel()
            requested.get()?.text != null && requested.get()?.text?.isNotEmpty() == true && !workerRunning
        }
        if (ready) schedule()
    }

    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        // Compose's VisualTransformation cannot receive a viewport offset with an identity
        // mapping; a partial annotated string would shift every offset. Always request a
        // complete render, while the highlighter still prioritizes the viewport slice.
        val req = Request(raw, 0, raw.length)
        var cancelPending = false
        var changed = false
        synchronized(workerLock) {
            if (pendingText != null && pendingText != raw) {
                pendingText = null
                cancelPending = true
            }
            if (requested.get() != req && pendingText != raw) {
                changed = true
                if (raw.isEmpty()) {
                    requested.set(req)
                    activeToken?.cancel()
                } else {
                    pendingText = raw
                }
            }
        }
        if (cancelPending) {
            pendingHighlight?.let { mainHandler.removeCallbacks(it) }
            pendingHighlight = null
        }
        if (changed && raw.isNotEmpty()) {
            // Coalesce highlighter requests while typing. The text remains visible with the
            // base color immediately; syntax colors catch up once keys pause.
            val runnable = Runnable {
                val pending: String
                synchronized(workerLock) {
                    pending = pendingText ?: return@Runnable
                    pendingText = null
                    requested.set(Request(pending, 0, pending.length))
                    activeToken?.cancel()
                }
                pendingHighlight = null
                schedule()
            }
            pendingHighlight = runnable
            mainHandler.postDelayed(runnable, 100L)
        }
        val out = rendered.value
        return TransformedText(if (out != null && out.text == raw) out else text, OffsetMapping.Identity)
    }

    private fun schedule() {
        synchronized(workerLock) {
            if (workerRunning) return
            workerRunning = true
        }
        tokenPool.execute {
            try {
                while (true) {
                    val req: Request
                    val live = CancellationToken()
                    synchronized(workerLock) {
                        val current = requested.get()
                        if (current == null || current.text.isEmpty()) {
                            activeToken = null
                            workerRunning = false
                            return@execute
                        }
                        req = current
                        activeToken = live
                    }
                    val vp = viewport
                    val result = runCatching {
                        val snapshot = req.text
                        val tokens = engine.tokenizeViewport(snapshot, vp, live)
                        if (live.isCancelled()) null
                        else renderSyntaxTokensV2(snapshot, engine.lastPlugin, tokens, fallback, vp)
                    }.getOrNull()
                    if (live.isCancelled()) continue
                    val stale = synchronized(workerLock) { requested.get() != req }
                    if (stale) continue
                    if (result != null) {
                        Handler(Looper.getMainLooper()).post {
                            val mayPublish = synchronized(workerLock) {
                                requested.get() == req && pendingText == null && viewport == vp
                            }
                            if (mayPublish) {
                                rendered.value = result
                                readyTick.onReady()
                            }
                        }
                    }
                    synchronized(workerLock) {
                        if (activeToken === live) activeToken = null
                        workerRunning = false
                    }
                    return@execute
                }
            } catch (_: Throwable) {
                synchronized(workerLock) {
                    activeToken = null
                    workerRunning = false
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
    private var lastComplete: Boolean = false
    private var pieces: List<Triple<Int, Int, String>> = emptyList()
    private var pieceTokens: List<List<SyntaxToken>> = emptyList()
    private var pieceInState: List<String> = emptyList()
    private var pieceOutState: List<SyntaxTokenizer.PieceState> = emptyList()

    private val pkgImportRegex = Regex("""(?m)^\s*(package|import)\s+([A-Za-z0-9_.*]+)""")

    private fun augmentPackageImport(text: String, tokens: List<SyntaxToken>, upTo: Int = text.length): List<SyntaxToken> {
        // package/import declarations live at the top of a file. Never scan the whole
        // document (or every token for every match) for a large source file.
        val head = text.substring(0, minOf(text.length, PACKAGE_HEAD_CHARS, upTo))
        val matches = pkgImportRegex.findAll(head).take(80).toList()
        if (matches.isEmpty()) return tokens
        val extra = ArrayList<SyntaxToken>()
        val ranges = ArrayList<IntRange>()
        for (m in matches) {
            val kwRange = m.groups[1]?.range ?: continue
            val pathRange = m.groups[2]?.range ?: continue
            if (inShieldedToken(tokens, kwRange.first) || inShieldedToken(tokens, pathRange.first)) continue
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

    private fun inShieldedToken(tokens: List<SyntaxToken>, pos: Int): Boolean {
        var lo = 0
        var hi = tokens.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val t = tokens[mid]
            when {
                pos < t.start -> hi = mid - 1
                pos >= t.end -> lo = mid + 1
                else -> return t.scope.startsWith("comment") || t.scope.startsWith("string")
            }
        }
        return false
    }

    fun tokenize(text: String, token: CancellationToken = CancellationToken()): List<SyntaxToken> {
        if (onMain()) return lastTokens
        if (text === lastText && lastComplete) return lastTokens
        return tokenizePrefix(text, Int.MAX_VALUE, token, true)
    }

    /** Highlight only the viewport and a little context; prefix state is reused from the chunk cache. */
    fun tokenizeViewport(text: String, viewport: IntRange?, token: CancellationToken = CancellationToken()): List<SyntaxToken> {
        if (onMain() || viewport == null || text.length <= 16_000) return tokenize(text, token)
        if (text === lastText && lastComplete) {
            return lastTokens.filter { it.end > viewport.first && it.start < viewport.last }
        }
        val start = (viewport.first - 2000).coerceAtLeast(0)
        val end = (viewport.last + 3000).coerceAtMost(text.length)
        val prefix = tokenizePrefix(text, end, token, false)
        return prefix.filter { it.end > start && it.start < end }
    }

    private fun tokenizePrefix(text: String, limit: Int, token: CancellationToken, full: Boolean): List<SyntaxToken> {
        if (onMain() || token.isCancelled()) return lastTokens
        val nextPieces = splitPieces(text)
        val outTokens = ArrayList<SyntaxToken>()
        val outPieceTokens = ArrayList<List<SyntaxToken>>()
        val outIn = ArrayList<String>()
        val outOut = ArrayList<SyntaxTokenizer.PieceState>()
        var state = SyntaxTokenizer.PieceState()
        val oldIndex = HashMap<String, Int>(pieces.size * 2)
        for (j in pieces.indices) {
            val p = pieces[j]
            oldIndex["${p.first}:${p.second - p.first}:${pieceInState[j]}"] = j
        }
        val usedPieces = ArrayList<Triple<Int, Int, String>>()
        for (i in nextPieces.indices) {
            if (token.isCancelled()) return lastTokens
            val (start, end, part) = nextPieces[i]
            val inKey = state.key()
            outIn.add(inKey)
            val j = oldIndex["$start:${part.length}:$inKey"]
            if (j != null && j < pieceTokens.size && pieces[j].third == part && lastText.regionMatches(start, part, 0, part.length)) {
                val cached = pieceTokens[j]
                outPieceTokens.add(cached)
                outTokens.addAll(cached)
                if (j < pieceOutState.size) state = pieceOutState[j].copy()
            } else {
                val local = SyntaxTokenizer.tokenize(part, plugin, state)
                val absolute = local.map { SyntaxToken(it.start + start, it.end + start, it.scope) }
                outPieceTokens.add(absolute)
                outTokens.addAll(absolute)
            }
            outOut.add(state.copy())
            usedPieces.add(nextPieces[i])
            if (end >= limit) break
        }
        if (token.isCancelled()) return lastTokens
        val sorted = outTokens.filter { it.start >= 0 && it.start < it.end && it.end <= text.length }.sortedBy { it.start }
        lastText = text
        val processedEnd = usedPieces.lastOrNull()?.second ?: 0
        lastTokens = augmentPackageImport(text, sorted, processedEnd)
        lastComplete = full && usedPieces.size == nextPieces.size
        pieces = usedPieces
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
    val captures: Map<Int, String> = emptyMap(),
    /** MT `group` matcher: a named define reference or an inline list of matchers. */
    val group: List<SyntaxPattern> = emptyList(),
    /** MT `number` matcher; match already carries the generated regex when available. */
    val number: Boolean = false,
    val mustMatchEnd: Boolean = false,
    val childrenStyle: String? = null,
    /** Words extracted from `keywordsToRegex`, matched with a hash lookup instead of a regex. */
    val keywords: Set<String> = emptySet()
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
private const val MAX_MERGED_RULES = 20
private const val MAX_TOKENS = 50_000
private const val PACKAGE_HEAD_CHARS = 32_000
private val tokenPool = Executors.newFixedThreadPool(2)
private val pluginPool = Executors.newFixedThreadPool(2)
private fun onMain() = Looper.myLooper() == Looper.getMainLooper()

/** 拒绝真正危险的嵌套量词，但允许 *? / +? 这类正常非贪婪写法 */
private fun safePattern(src: String, flags: Int = 0): Pattern? {
    if (src.length > 4000) return null
    val bad = Regex("""(?:\((?:[^()]|\([^()]*\))*\)|\.|\[[^]]*\])[+*](?:[+*]|\{\d*,?\d*\})""")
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
    val source = raw.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n')
    return MtsxDsl.parse(source)
}

fun parseFromMtsxAsync(raw: String, done: (SyntaxPlugin?) -> Unit) {
    pluginPool.execute {
        val result = parseFromMtsx(raw)
        Handler(Looper.getMainLooper()).post { done(result) }
    }
}

object SyntaxTokenizer {
    data class Rule(
        val open: Pattern, val close: Pattern?, val scope: String,
        val children: List<SyntaxPattern>, val single: Boolean,
        val shield: Boolean = scope.substringBefore('.').lowercase() in setOf("comment", "string"),
        val captures: Map<Int, String> = emptyMap(),
        val childrenStyle: String? = null,
        val mustMatchEnd: Boolean = false,
        val order: Int = 0
    )

    private val cacheLock = Any()
    private val ruleCache = java.util.WeakHashMap<SyntaxPlugin, MutableMap<Int, List<Rule>>>()

    private fun rulesOf(plugin: SyntaxPlugin, flags: Int): List<Rule> {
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

    private fun buildRules(plugin: SyntaxPlugin, flags: Int): List<Rule> {
        fun expand(patterns: List<SyntaxPattern>, path: MutableSet<String>, depth: Int, budget: IntArray): List<Rule> {
            if (depth > MAX_DEPTH || budget[0] <= 0) return emptyList()
            val result = ArrayList<Rule>()
            for (x in patterns) {
                if (--budget[0] < 0) break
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
                if (x.builtin != null || x.include != null) continue
                // `group` is a matcher collection, either an inline list or a named define
                // already expanded by MtsxDsl. Its members participate in this rule set.
                if (x.group.isNotEmpty()) {
                    result.addAll(expand(x.group, path, depth + 1, budget))
                    continue
                }
                // Top-level `keywordsToRegex` is served by KeywordLookup. Nested keyword
                // rules still need a regex because they only apply inside their container.
                if (x.keywords.isNotEmpty() && depth == 0) continue
                val single = x.match != null
                val open = x.match ?: (if (x.number) SyntaxBuiltin.JAVA_NUMBER.match else x.start)
                if (open.isNullOrEmpty()) {
                    result.addAll(expand(if (x.match != null) emptyList() else x.contains, path, depth + 1, budget))
                    continue
                }
                val openRe = safePattern(open, flags) ?: continue
                if (!single && x.end.isNullOrEmpty()) continue
                val closeRe = if (single) null else safePattern(x.end ?: "", flags) ?: continue
                val scope = x.scope.ifBlank { "text" }
                result.add(Rule(openRe, closeRe, scope, x.contains, single,
                    scope.substringBefore('.').lowercase() in setOf("comment", "string"),
                    x.captures, x.childrenStyle, x.mustMatchEnd))
            }
            return result
        }
        val root = ArrayList<Rule>()
        val budget = intArrayOf(4096)
        plugin.blockStart?.takeIf { it.isNotEmpty() }?.let { bs ->
            plugin.blockEnd?.takeIf { it.isNotEmpty() }?.let { be ->
                val open = safePattern(Pattern.quote(bs))
                val close = safePattern(Pattern.quote(be))
                if (open != null && close != null) root.add(Rule(open, close, "comment", emptyList(), false, true))
            }
        }
        plugin.lineComment?.takeIf { it.isNotEmpty() }?.let { lc ->
            runCatching { Pattern.compile(Pattern.quote(lc) + "[^\r\n]*") }.getOrNull()?.let {
                root.add(Rule(it, null, "comment", emptyList(), true, true))
            }
        }
        root.addAll(expand(plugin.patterns, hashSetOf(), 0, budget))
        val sorted = root.sortedBy { if (it.shield) 0 else 1 }
            .mapIndexed { i, r -> r.copy(order = i) }
        // Merge simple single-line rules that share a scope. This turns hundreds of
        // separate find() calls per token into a few alternating regexes. Rules with
        // captures, children, backreferences, inline flags, or named groups stay separate.
        val merged = ArrayList<Rule>()
        fun eligible(r: Rule) = !r.shield && r.single && r.close == null && r.children.isEmpty() &&
            r.captures.isEmpty() && r.childrenStyle == null && !r.mustMatchEnd && mergeable(r.open.pattern())
        var i = 0
        while (i < sorted.size) {
            val first = sorted[i]
            if (!eligible(first)) {
                merged.add(first)
                i++
                continue
            }
            val batch = ArrayList<Rule>()
            batch.add(first)
            var j = i + 1
            while (j < sorted.size && batch.size < MAX_MERGED_RULES && eligible(sorted[j]) &&
                sorted[j].scope == first.scope) {
                batch.add(sorted[j])
                j++
            }
            if (batch.size == 1) merged.add(first)
            else {
                val source = batch.joinToString("|") { "(?:" + it.open.pattern() + ")" }
                val pattern = safePattern(source, flags)
                if (pattern != null) merged.add(first.copy(open = pattern)) else merged.addAll(batch)
            }
            i = if (batch.size == 1) i + 1 else j
        }
        return merged
    }

    private fun mergeable(src: String): Boolean {
        if (src.length > 2000) return false
        if (src.contains("(?")) return false
        if (Regex("""\\[1-9]""").containsMatchIn(src)) return false
        if (src.contains("\\k<") || src.contains("\\G")) return false
        return true
    }

    data class PieceState(var quote: Char? = null, var blockCommentRule: Rule? = null, var blockCommentRuleId: Int = -1) {
        fun key() = "${quote ?: ""}|$blockCommentRuleId"
        fun copy() = PieceState(quote, blockCommentRule, blockCommentRuleId)
    }

    private data class ScanState(var quote: Char? = null, var blockCommentRuleId: Int = -1)

    private fun collectKeywordGroups(patterns: List<SyntaxPattern>, out: MutableList<Pair<Set<String>, String>>) {
        for (p in patterns) {
            if (p.keywords.isNotEmpty()) out.add(p.keywords to p.scope.ifBlank { "keyword" })
            if (p.group.isNotEmpty()) collectKeywordGroups(p.group, out)
        }
    }

    private class KeywordLookup(groups: List<Pair<Set<String>, String>>, private val ci: Boolean) {
        private val buckets = HashMap<Char, MutableList<Pair<String, String>>>()
        init {
            for ((words, scope) in groups) for (raw in words) {
                if (raw.isEmpty()) continue
                val word = if (ci) raw.lowercase() else raw
                val key = if (ci) word[0].lowercaseChar() else word[0]
                buckets.getOrPut(key) { ArrayList() }.add(word to scope)
            }
        }
        fun find(word: String): String? {
            if (word.isEmpty()) return null
            val w = if (ci) word.lowercase() else word
            val list = buckets[if (ci) w[0].lowercaseChar() else w[0]] ?: return null
            return list.firstOrNull { it.first == w }?.second
        }
    }

    fun tokenize(text: String, plugin: SyntaxPlugin, initial: PieceState = PieceState()): List<SyntaxToken> {
        if (onMain()) return emptyList()
        return runCatching {
            val flags = Pattern.MULTILINE or if (plugin.caseInsensitive) (Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE) else 0
            val rules = rulesOf(plugin, flags)
            val keywordGroups = ArrayList<Pair<Set<String>, String>>()
            for (k in plugin.keywords) keywordGroups.add(setOf(k) to "keyword")
            collectKeywordGroups(plugin.patterns, keywordGroups)
            val keywords = KeywordLookup(keywordGroups, plugin.caseInsensitive)
            val word = Pattern.compile("[\\p{L}\\p{N}_]+")
            val tokens = ArrayList<SyntaxToken>()
            val state = ScanState(initial.quote, initial.blockCommentRuleId)
            state.blockCommentRuleId = initial.blockCommentRuleId
            var lineStart = 0
            while (lineStart <= text.length) {
                val nl = text.indexOf('\n', lineStart)
                val lineEnd = if (nl < 0) text.length else nl
                val list = ArrayList<SyntaxToken>()
                scanRange(text, lineStart, lineEnd, rules, keywords, word, list, state, 0)
                tokens.addAll(list)
                if (nl < 0) break
                lineStart = nl + 1
            }
            initial.quote = state.quote
            initial.blockCommentRule = if (state.blockCommentRuleId >= 0) rules.getOrNull(state.blockCommentRuleId) else null
            initial.blockCommentRuleId = state.blockCommentRuleId
            val sorted = tokens.filter { it.start >= 0 && it.start < it.end && it.end <= text.length }.sortedBy { it.start }
            if (sorted.size <= MAX_TOKENS) sorted
            else sorted.filter { t ->
                val s = t.scope.lowercase()
                s.startsWith("comment") || s.startsWith("string") || s.startsWith("keyword")
            }
        }.getOrElse { emptyList() }
    }

    private fun scanRange(
        text: String, lo: Int, hi: Int, rules: List<Rule>, keywords: KeywordLookup,
        word: Pattern, out: MutableList<SyntaxToken>, state: ScanState, depth: Int
    ) {
        if (lo >= hi || depth > MAX_DEPTH) return
        var pos = lo
        val carried = if (state.blockCommentRuleId >= 0) rules.getOrNull(state.blockCommentRuleId) else null
        if (carried != null) {
            val close = carried.close
            if (close == null) {
                state.blockCommentRuleId = -1
            } else {
                val m = close.matcher(text).region(pos, hi).useAnchoringBounds(false)
                if (m.find()) {
                    val stop = m.end()
                    out.add(SyntaxToken(pos, stop, carried.scope))
                    state.blockCommentRuleId = -1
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
            var bestMatcher: java.util.regex.Matcher? = null
            var shieldStart = hi
            for (r in rules) {
                // Skip rules whose first match cannot beat a candidate already found. This
                // avoids scanning the rest of a long line for every rule after a match at pos.
                if (r.shield && shieldStart == pos && bestStart == pos) continue
                if (!r.shield && bestStart == pos && shieldStart == pos) continue
                val m = r.open.matcher(text).region(pos, hi).useAnchoringBounds(false)
                if (!m.find()) continue
                val a = m.start(); val b = m.end()
                if (b <= a) continue
                if (r.shield && a < shieldStart) shieldStart = a
                if (!r.shield && shieldStart <= a) continue
                if (a < bestStart || (a == bestStart && (best == null || r.order < best.order))) {
                    best = r; bestStart = a; bestEnd = b; bestMatcher = m
                }
                // At this position, shield rules sort first and the first matching rule
                // is sufficient; remaining rules cannot improve the earliest position.
                if (bestStart == pos && (best?.shield == true || shieldStart == pos)) break
            }
            if (depth == 0) {
                val stop = if (best == null) hi else minOf(bestStart, shieldStart)
                val m = word.matcher(text).region(pos, stop)
                while (m.find()) {
                    keywords.find(m.group())?.let { scope ->
                        out.add(SyntaxToken(m.start(), m.end(), scope))
                    }
                }
            }
            if (best == null) break
            if (!best.shield && bestEnd > shieldStart) bestEnd = shieldStart
            if (bestStart < pos || bestStart >= bestEnd || bestEnd > hi) break
            var end = bestEnd
            var innerEnd = end
            var quoteChar: Char? = null
            val bestClose = best.close
            if (bestClose != null) {
                val m = bestClose.matcher(text).region(bestEnd, hi).useAnchoringBounds(false)
                if (m.find()) { innerEnd = m.start(); end = m.end() }
                else if (best.mustMatchEnd) {
                    // MT mustMatchEnd rules fail to match instead of spanning to line end.
                    pos = bestStart + 1
                    continue
                } else {
                    innerEnd = hi; end = hi
                    state.blockCommentRuleId = rules.indexOf(best)
                }
            } else if (best.single) {
                quoteChar = when {
                    best.childrenStyle?.contains("string") == true -> '"'
                    best.scope.startsWith("string") && (best.open.pattern().contains("\"") || best.open.pattern().contains("'")) ->
                        if (best.open.pattern().contains("\"")) '"' else '\''
                    else -> null
                }
            }
            out.add(SyntaxToken(bestStart, end, best.scope))
            if (best.captures.isNotEmpty() && bestMatcher != null) {
                for ((group, capScope) in best.captures) {
                    if (group <= 0 || group > bestMatcher.groupCount()) continue
                    val cs = runCatching { bestMatcher.start(group) }.getOrDefault(-1)
                    val ce = runCatching { bestMatcher.end(group) }.getOrDefault(-1)
                    if (cs >= 0 && ce > cs) out.add(SyntaxToken(cs.coerceAtLeast(lo), ce.coerceAtMost(end), capScope))
                }
            }
            if (quoteChar != null) {
                state.quote = if (text.substring(bestStart, end).count { it == quoteChar } % 2 == 1) quoteChar else null
            }
            if (best.children.isNotEmpty() && bestEnd < innerEnd && depth < MAX_DEPTH)
                scanRange(text, bestEnd, innerEnd, rules, keywords, word, out, state, depth + 1)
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
        // includes may reference definitions from another engine; resolve aliases in a small pass.
        repeat(4) {
            var added = false
            for ((k, v) in defs.toList()) {
                for (x in v) {
                    val name = x.include ?: x.builtin ?: continue
                    val target = name.removePrefix("#")
                    if (target !in defs && target in otherDefs(all)) { defs[target] = otherDefs(all)[target]!!; added = true }
                }
            }
            if (!added) return@repeat
        }
        return p.copy(defines = defs)
    }
    private fun otherDefs(all: List<SyntaxPlugin>): Map<String, List<SyntaxPattern>> {
        val out = HashMap<String, List<SyntaxPattern>>()
        for (p in all) for ((k, v) in p.defines) if (k !in out) out[k] = v
        return out
    }

    private fun load(context: Context): Index {
        val result = linkedMapOf<String, SyntaxPlugin>()
        val constants = linkedMapOf<String, Int>()
        fun register(p: SyntaxPlugin?) {
            if (p == null) return
            // 重复 id 时保留后处理的定义，避免旧版资源覆盖用户自定义语法。
            result[p.id] = p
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
    private data class Request(val text: String, val start: Int, val end: Int)
    private val requested = AtomicReference<Request?>(null)
    private val workerLock = Any()
    private var workerRunning = false
    private var activeToken: CancellationToken? = null
    // Start with a bounded top-of-file viewport before Compose reports its first layout.
    @Volatile private var viewport: IntRange? = 0..4000

    /** Called by the editor while scrolling, with visible character offsets. */
    fun setViewport(startChar: Int, endChar: Int) {
        val next = if (endChar > startChar) (startChar.coerceAtLeast(0)..endChar.coerceAtLeast(startChar)) else null
        if (next == viewport) return
        viewport = next
        val ready = synchronized(workerLock) {
            activeToken?.cancel()
            requested.get()?.text != null && requested.get()?.text?.isNotEmpty() == true && !workerRunning
        }
        if (ready) schedule()
    }

    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        // Compose's VisualTransformation cannot receive a viewport offset with an identity
        // mapping; a partial annotated string would shift every offset. Always request a
        // complete render, while the highlighter still prioritizes the viewport slice.
        val req = Request(raw, 0, raw.length)
        val changed: Boolean
        synchronized(workerLock) {
            changed = requested.get() != req
            if (changed) {
                requested.set(req)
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
            try {
                while (true) {
                    val req: Request
                    val live = CancellationToken()
                    synchronized(workerLock) {
                        val current = requested.get()
                        if (current == null || current.text.isEmpty()) {
                            activeToken = null
                            workerRunning = false
                            return@execute
                        }
                        req = current
                        activeToken = live
                    }
                    val vp = viewport
                    val result = runCatching {
                        val snapshot = req.text
                        val tokens = engine.tokenizeViewport(snapshot, vp, live)
                        if (live.isCancelled()) null
                        else renderSyntaxTokensV2(snapshot, engine.lastPlugin, tokens, fallback)
                    }.getOrNull()
                    if (live.isCancelled()) continue
                    val stale = synchronized(workerLock) { requested.get() != req }
                    if (stale) continue
                    if (result != null) {
                        Handler(Looper.getMainLooper()).post {
                            if (requested.get() == req && viewport == vp) {
                                rendered.value = result
                                readyTick.onReady()
                            }
                        }
                    }
                    synchronized(workerLock) {
                        if (activeToken === live) activeToken = null
                        workerRunning = false
                    }
                    return@execute
                }
            } catch (_: Throwable) {
                synchronized(workerLock) {
                    activeToken = null
                    workerRunning = false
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
    private var lastComplete: Boolean = false
    private var pieces: List<Triple<Int, Int, String>> = emptyList()
    private var pieceTokens: List<List<SyntaxToken>> = emptyList()
    private var pieceInState: List<String> = emptyList()
    private var pieceOutState: List<SyntaxTokenizer.PieceState> = emptyList()

    private val pkgImportRegex = Regex("""(?m)^\s*(package|import)\s+([A-Za-z0-9_.*]+)""")

    private fun augmentPackageImport(text: String, tokens: List<SyntaxToken>, upTo: Int = text.length): List<SyntaxToken> {
        // package/import declarations live at the top of a file. Never scan the whole
        // document (or every token for every match) for a large source file.
        val head = text.substring(0, minOf(text.length, PACKAGE_HEAD_CHARS, upTo))
        val matches = pkgImportRegex.findAll(head).take(80).toList()
        if (matches.isEmpty()) return tokens
        val extra = ArrayList<SyntaxToken>()
        val ranges = ArrayList<IntRange>()
        for (m in matches) {
            val kwRange = m.groups[1]?.range ?: continue
            val pathRange = m.groups[2]?.range ?: continue
            if (inShieldedToken(tokens, kwRange.first) || inShieldedToken(tokens, pathRange.first)) continue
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

    private fun inShieldedToken(tokens: List<SyntaxToken>, pos: Int): Boolean {
        var lo = 0
        var hi = tokens.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val t = tokens[mid]
            when {
                pos < t.start -> hi = mid - 1
                pos >= t.end -> lo = mid + 1
                else -> return t.scope.startsWith("comment") || t.scope.startsWith("string")
            }
        }
        return false
    }

    fun tokenize(text: String, token: CancellationToken = CancellationToken()): List<SyntaxToken> {
        if (onMain()) return lastTokens
        if (text === lastText && lastComplete) return lastTokens
        return tokenizePrefix(text, Int.MAX_VALUE, token, true)
    }

    /** Highlight only the viewport and a little context; prefix state is reused from the chunk cache. */
    fun tokenizeViewport(text: String, viewport: IntRange?, token: CancellationToken = CancellationToken()): List<SyntaxToken> {
        if (onMain() || viewport == null || text.length <= 16_000) return tokenize(text, token)
        if (text === lastText && lastComplete) {
            return lastTokens.filter { it.end > viewport.first && it.start < viewport.last }
        }
        val start = (viewport.first - 2000).coerceAtLeast(0)
        val end = (viewport.last + 3000).coerceAtMost(text.length)
        val prefix = tokenizePrefix(text, end, token, false)
        return prefix.filter { it.end > start && it.start < end }
    }

    private fun tokenizePrefix(text: String, limit: Int, token: CancellationToken, full: Boolean): List<SyntaxToken> {
        if (onMain() || token.isCancelled()) return lastTokens
        val nextPieces = splitPieces(text)
        val outTokens = ArrayList<SyntaxToken>()
        val outPieceTokens = ArrayList<List<SyntaxToken>>()
        val outIn = ArrayList<String>()
        val outOut = ArrayList<SyntaxTokenizer.PieceState>()
        var state = SyntaxTokenizer.PieceState()
        val oldIndex = HashMap<String, Int>(pieces.size * 2)
        for (j in pieces.indices) {
            val p = pieces[j]
            oldIndex["${p.first}:${p.second - p.first}:${pieceInState[j]}"] = j
        }
        val usedPieces = ArrayList<Triple<Int, Int, String>>()
        for (i in nextPieces.indices) {
            if (token.isCancelled()) return lastTokens
            val (start, end, part) = nextPieces[i]
            val inKey = state.key()
            outIn.add(inKey)
            val j = oldIndex["$start:${part.length}:$inKey"]
            if (j != null && j < pieceTokens.size && pieces[j].third == part && lastText.regionMatches(start, part, 0, part.length)) {
                val cached = pieceTokens[j]
                outPieceTokens.add(cached)
                outTokens.addAll(cached)
                if (j < pieceOutState.size) state = pieceOutState[j].copy()
            } else {
                val local = SyntaxTokenizer.tokenize(part, plugin, state)
                val absolute = local.map { SyntaxToken(it.start + start, it.end + start, it.scope) }
                outPieceTokens.add(absolute)
                outTokens.addAll(absolute)
            }
            outOut.add(state.copy())
            usedPieces.add(nextPieces[i])
            if (end >= limit) break
        }
        if (token.isCancelled()) return lastTokens
        val sorted = outTokens.filter { it.start >= 0 && it.start < it.end && it.end <= text.length }.sortedBy { it.start }
        lastText = text
        val processedEnd = usedPieces.lastOrNull()?.second ?: 0
        lastTokens = augmentPackageImport(text, sorted, processedEnd)
        lastComplete = full && usedPieces.size == nextPieces.size
        pieces = usedPieces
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
