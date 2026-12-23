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
    val contains: List<SyntaxPattern> = emptyList()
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
private const val MAX_CHUNK = 4096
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
        val shield: Boolean = scope.substringBefore('.').lowercase() in setOf("comment", "string")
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
                val single = x.match != null
                val open = x.match ?: x.start
                if (open.isNullOrEmpty()) {
                    result.addAll(expand(if (x.match != null) emptyList() else x.contains, path, depth + 1, budget))
                    continue
                }
                val openRe = safePattern(open, flags) ?: continue
                val endSrc = if (single) null else x.end
                if (endSrc.isNullOrEmpty()) continue
                val closeRe = if (single) null else safePattern(endSrc, flags) ?: continue
                result.add(Rule(openRe, closeRe, x.scope.ifBlank { "text" }, x.contains, single,
                    x.scope.substringBefore('.').lowercase() in setOf("comment", "string")))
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
        return root.sortedBy { if (it.shield) 0 else 1 }
    }

    data class PieceState(var quote: Char? = null, var blockCommentRule: Rule? = null, var blockCommentRuleId: Int = -1) {
        fun key() = "${quote ?: ""}|$blockCommentRuleId"
        fun copy() = PieceState(quote, blockCommentRule, blockCommentRuleId)
    }

    private data class ScanState(var quote: Char? = null, var quoteRule: Rule? = null, var blockCommentRule: Rule? = null, var blockCommentRuleId: Int = -1)

    fun tokenize(text: String, plugin: SyntaxPlugin, initial: PieceState = PieceState()): List<SyntaxToken> {
        if (onMain()) return emptyList()
        return runCatching {
            val flags = Pattern.MULTILINE or if (plugin.caseInsensitive) (Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE) else 0
            val rules = rulesOf(plugin, flags)
            val keywords = plugin.keywords.map { if (plugin.caseInsensitive) it.lowercase() else it }.toHashSet()
            val word = Pattern.compile("[\\p{L}\\p{N}_]+")
            val tokens = ArrayList<SyntaxToken>()
            val state = ScanState(initial.quote, null, initial.blockCommentRule)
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
            initial.blockCommentRule = state.blockCommentRule
            initial.blockCommentRuleId = state.blockCommentRuleId
            tokens.filter { it.start >= 0 && it.start < it.end && it.end <= text.length }.sortedBy { it.start }
        }.getOrElse { emptyList() }
    }

    private fun scanRange(
        text: String, lo: Int, hi: Int, rules: List<Rule>, keywords: Set<String>,
        word: Pattern, out: MutableList<SyntaxToken>, state: ScanState, depth: Int
    ) {
        if (lo >= hi || depth > MAX_DEPTH) return
        var pos = lo
        val carried = state.blockCommentRule
        if (carried != null) {
            val close = carried.close
            if (close == null) {
                state.blockCommentRule = null
                state.blockCommentRuleId = -1
            } else {
                val m = close.matcher(text).region(pos, hi).useAnchoringBounds(false)
                if (m.find()) {
                    val stop = m.end()
                    out.add(SyntaxToken(pos, stop, "comment"))
                    state.blockCommentRule = null
                    state.blockCommentRuleId = -1
                    pos = stop
                } else {
                    out.add(SyntaxToken(pos, hi, "comment"))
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
            for (r in rules) {
                val m = r.open.matcher(text).region(pos, hi).useAnchoringBounds(false)
                if (!m.find()) continue
                val a = m.start(); val b = m.end()
                if (b <= a) continue
                if (r.shield && a < shieldStart) shieldStart = a
                if (!r.shield && shieldStart <= a) continue
                if (a < bestStart || (a == bestStart && best == null)) { best = r; bestStart = a; bestEnd = b }
                if (bestStart == pos) break
            }
            if (depth == 0 && keywords.isNotEmpty()) {
                val stop = if (best == null) hi else minOf(bestStart, shieldStart)
                val m = word.matcher(text).region(pos, stop)
                while (m.find()) {
                    val s = m.group()
                    if (s.lowercase() in keywords || s in keywords) out.add(SyntaxToken(m.start(), m.end(), "keyword"))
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
                else {
                    innerEnd = hi; end = hi
                    state.blockCommentRule = best
                    state.blockCommentRuleId = rules.indexOf(best)
                }
            } else if (best.single) {
                quoteChar = when { best.open.pattern().contains("\"") -> '"'; best.open.pattern().contains("'") -> '\''; else -> null }
            }
            out.add(SyntaxToken(bestStart, end, best.scope))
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
            try {
                while (true) {
                    val snapshot: String
                    val live = CancellationToken()
                    synchronized(workerLock) {
                        snapshot = requested.get() ?: ""
                        if (snapshot.isEmpty()) {
                            activeToken = null
                            workerRunning = false
                            return@execute
                        }
                        activeToken = live
                    }
                    val result = runCatching {
                        val tokens = engine.tokenize(snapshot, live)
                        if (live.isCancelled()) null
                        else renderSyntaxTokensV2(snapshot, engine.lastPlugin, tokens, fallback)
                    }.getOrNull()
                    if (live.isCancelled()) continue
                    val stale = synchronized(workerLock) { requested.get() != snapshot }
                    if (stale) continue
                    if (result != null) {
                        Handler(Looper.getMainLooper()).post {
                            if (requested.get() == snapshot) { rendered.value = result; readyTick.onReady() }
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
    private var pieces: List<Triple<Int, Int, String>> = emptyList()
    private var pieceTokens: List<List<SyntaxToken>> = emptyList()
    private var pieceInState: List<String> = emptyList()
    private var pieceOutState: List<SyntaxTokenizer.PieceState> = emptyList()

    private val pkgImportRegex = Regex("""(?m)^\s*(package|import)\s+([A-Za-z0-9_.*]+)""")

    private fun augmentPackageImport(text: String, tokens: List<SyntaxToken>): List<SyntaxToken> {
        val matches = pkgImportRegex.findAll(text).toList()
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

    fun tokenize(text: String, token: CancellationToken = CancellationToken()): List<SyntaxToken> {
        if (onMain() || text === lastText) return lastTokens
        if (token.isCancelled()) return lastTokens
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
                outOut.add(state)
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
