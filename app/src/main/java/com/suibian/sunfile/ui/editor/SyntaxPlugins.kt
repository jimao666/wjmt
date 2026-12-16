package com.suibian.sunfile.ui.editor

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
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
private const val LARGE_LINE = 20_000
private val tokenPool = Executors.newFixedThreadPool(2)
private val pluginPool = Executors.newFixedThreadPool(2)
private val revisionCounter = AtomicInteger(0)
private fun onMain() = Looper.myLooper() == Looper.getMainLooper()
private fun safePattern(src: String, flags: Int = 0): Pattern? {
    if (src.length > 4000) return null
    // 常见灾难性回溯：量词内再含量词或长交替
    val bad = Regex("""(?:\((?:[^()]|\([^()]*\))*\)|\.|\[[^]]*\])[+*?](?:[+*?]|\{\d*,?\d*\})""")
    if (bad.containsMatchIn(src)) return null
    return runCatching { Pattern.compile(src, flags) }.getOrNull()
}
private fun JSONObject.str(key: String) = (opt(key) as? String)?.takeIf { it.isNotBlank() }
private fun items(v: Any?): List<Any> = when (v) {
    is JSONArray -> (0 until v.length()).mapNotNull { v.opt(it) }
    null, JSONObject.NULL -> emptyList()
    else -> listOf(v)
}
private fun colorInt(v: Any?, depth: Int = 0): Int? = runCatching {
    if (depth > 4) return@runCatching null
    when (v) {
        is Number -> v.toLong().toInt()
        is JSONArray -> colorInt(v.opt(0), depth + 1)
        is JSONObject -> colorInt(v.opt("light"), depth + 1)
        is String -> {
            val s = v.trim()
            if (s.startsWith("0x", true)) s.drop(2).toLong(16).toInt()
            else if (!s.startsWith('#')) s.toLongOrNull()?.toInt() ?: android.graphics.Color.parseColor(s)
            else {
                val h = s.drop(1).let { if (it.length in 3..4) it.map { c -> "$c$c" }.joinToString("") else it }
                require(h.length == 6 || h.length == 8)
                (if (h.length == 6) "ff$h" else h).toLong(16).toInt()
            }
        }
        else -> null
    }
}.getOrNull()

private fun parseRules(raw: Any?, depth: Int): List<SyntaxPattern> {
    if (depth > MAX_DEPTH) return emptyList()
    return items(raw).mapNotNull { v ->
        val o = v as? JSONObject
        val literal = v as? String
        fun regex(k: String) = o?.str(k) ?: o?.optJSONObject(k)?.str("match")
        val match = regex("match")
        val ref = literal ?: o?.str("include") ?: match
        val builtin = o?.str("builtin") ?: ref?.takeIf { it.startsWith("__BUILTIN__") || (it.startsWith('#') && it.endsWith('#') && it.length > 2) }
        if (o == null && literal == null) return@mapNotNull null
        val children = o?.opt("contains") ?: o?.opt("patterns")
        SyntaxPattern(match = match, start = regex("start"), end = regex("end"),
            scope = o?.str("scope") ?: o?.str("color").orEmpty(), builtin = builtin,
            include = if (builtin == null) o?.str("include") ?: literal else null,
            contains = if (children == null) emptyList() else parseRules(children, depth + 1))
    }
}

fun parseFromJson(raw: String): SyntaxPlugin? = runCatching {
    val o = JSONObject(raw.removePrefix("\uFEFF"))
    val id = requireNotNull(o.str("id")).trim()
    val defines = linkedMapOf<String, List<SyntaxPattern>>()
    o.optJSONObject("defines")?.let { d -> for (key in d.keys()) defines[key] = parseRules(d.opt(key), 0) }
    val colors = linkedMapOf<String, Int>()
    runCatching {
        o.optJSONObject("colorMap")?.let { c ->
            for (key in c.keys()) runCatching { colorInt(c.opt(key))?.let { colors[key] = it } }
        }
    }
    SyntaxPlugin(id, o.str("name") ?: id,
        items(o.opt("extensions")).filterIsInstance<String>().map { it.trim().removePrefix("*.").trimStart('.').lowercase() }.filter { it.isNotEmpty() }.distinct(),
        items(o.opt("keywords")).filterIsInstance<String>().filter { it.isNotEmpty() }.toSet(),
        o.str("lineComment"), o.str("blockStart"), o.str("blockEnd"), o.optBoolean("caseInsensitive", false),
        parseRules(o.opt("patterns") ?: o.opt("contains"), 0), defines, colors)
}.getOrNull()

// 每次创建独立 JS 上下文，不注册 Java 对象、模块加载器或 IO；只加载可信插件。
private val mtGlue = """
(function(source) {
  'use strict';
  function list(x) { return x == null ? [] : Array.isArray(x) ? x : [x]; }
  function keywordsToRegex(...args) {
    const words = list(args).flat(Infinity).filter(x=>typeof x==='string').flatMap(x=>x.split(/[\s,|]+/)).filter(Boolean);
    return words.length ? '\\b(?:'+Array.from(new Set(words)).sort((a,b)=>b.length-a.length).map(w=>w.replace(/[.*+?${'$'}{}()|[\]\\]/g,'\\${'$'}&')).join('|')+')\\b' : '(?!)';
  }
  function rx(x) {
    if (typeof x === 'string' && x.length > 4000) return '(?!)';
    if (typeof x === 'string' && /(\\((?:[^()]|\\([^()]*\\))*\\)|\\.|\\[[^]]*\\])[+*?](?:[+*?]|\\{\\d*,?\\d*\\})/.test(x)) return '(?!)';
    if (x instanceof RegExp) {
      const f=(x.ignoreCase?'i':'')+(x.multiline?'m':'')+(x.dotAll?'s':'');
      return f ? '(?'+f+':'+x.source+')' : x.source;
    }
    if (x && typeof x==='object') return rx(x.match);
    return typeof x==='string' ? x.replace(/^#(\w+)#${'$'}/,'__BUILTIN__${'$'}1') : undefined;
  }
  function rules(xs, depth) {
    if (depth > $MAX_DEPTH) return [];
    return list(xs).map(x=>{
      if (typeof x==='string') return rx(x);
      if (x instanceof RegExp) return {match:rx(x),scope:'text'};
      if (!x) return null;
      return {match:rx(x.match),start:rx(x.start),end:rx(x.end),scope:x.scope||x.color,
        include:rx(x.include),builtin:rx(x.builtin),contains:rules(x.contains||x.patterns,depth+1)};
    });
  }
  const module={exports:null};
  const code=source.trim().replace(/^export\s+default\s+/, '').replace(/;+\s*${'$'}/,'');
  let p;
  try { p=eval('(\n'+code+'\n)'); }
  catch(e) { if (!(e instanceof SyntaxError)) throw e; p=eval(code); }
  p=module.exports||p;
  if (!p || typeof p!=='object') throw Error('syntax');
  const names=list(p.name), name=names[0]||p.id;
  const extensions=list(p.extensions||names.slice(1)).map(x=>String(x).replace(/^\*?\./,''));
  const out={name,id:p.id||String(name||extensions[0]||'').trim().toLowerCase().replace(/\s+/g,'_'),extensions,
    caseInsensitive:!!(p.ignoreCase||p.caseInsensitive),patterns:rules(p.contains||p.patterns,0),keywords:p.keywords,
    defines:Object.create(null),colorMap:Object.create(null),lineComment:p.lineComment,blockStart:p.blockStart,blockEnd:p.blockEnd};
  for (const c of list(p.comment)) {
    if (c.endsWith && typeof c!=='string') {out.blockStart=rx(c.startsWith);out.blockEnd=rx(c.endsWith);}
    else out.lineComment=rx(typeof c==='string'?c:c.startsWith);
  }
  for (const k of Object.keys(p.defines||{})) out.defines[k]=rules(p.defines[k],0);
  try {
    const colors=p.colors||p.colorMap||{};
    for (const k of Object.keys(colors)) {
      try {
        const c=colors[k], light=Array.isArray(c)?c[0]:(c && typeof c==='object'?c.light:c);
        if (typeof light==='string'||typeof light==='number') out.colorMap[k]=light;
      } catch (_) {}
    }
  } catch (_) {}
  return JSON.stringify(out);
})
""".trimIndent()

fun parseFromMtsx(raw: String): SyntaxPlugin? = runCatching {
    if (onMain()) return@runCatching null
    val js = app.cash.quickjs.QuickJs.create()
    try {
        val json = js.evaluate("$mtGlue(${JSONObject.quote(raw)})") as? String
        json?.let { parseFromJson(it) }
    } finally { js.close() }
}.getOrNull()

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

    private fun rulesOf(plugin: SyntaxPlugin, flags: Int): List<Rule> {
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
                val p = x
                val single = x.match != null
                val open = x.match ?: x.start
                if (open.isNullOrEmpty()) {
                    result.addAll(expand(if (x.match != null) emptyList() else x.contains, path, depth + 1, budget))
                    continue
                }
                val openRe = safePattern(open, flags) ?: continue
                val endSrc = if (single) null else x.end
                val closeRe = if (single) null else safePattern(endSrc ?: continue, flags) ?: continue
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

    data class PieceState(var quote: Char? = null, var blockCommentRule: Rule? = null) {
        fun key() = "${quote ?: ""}|${blockCommentRule?.let { System.identityHashCode(it) } ?: -1}"
        fun apply(k: String) {
            val a = k.split('|'); quote = a.getOrNull(0)?.takeIf { it.isNotEmpty() }?.firstOrNull()
            blockCommentRule = null
        }
    }

    private data class ScanState(var quote: Char? = null, var quoteRule: Rule? = null, var blockCommentRule: Rule? = null)

    /** 只应在后台调用；超长单行整行降级，不执行插件正则，避免灾难性回溯。 */
    fun tokenize(text: String, plugin: SyntaxPlugin, initial: PieceState = PieceState()): List<SyntaxToken> {
        if (onMain()) return emptyList()
        return runCatching {
            val flags = Pattern.MULTILINE or if (plugin.caseInsensitive) (Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE) else 0
            val rules = rulesOf(plugin, flags)
            val keywords = plugin.keywords.map { if (plugin.caseInsensitive) it.lowercase() else it }.toHashSet()
            val word = Pattern.compile("[\\p{L}\\p{N}_]+")
            val tokens = ArrayList<SyntaxToken>()
            val state = ScanState(initial.quote, null, initial.blockCommentRule)
            var lineStart = 0
            while (lineStart <= text.length) {
                val nl = text.indexOf('\n', lineStart)
                val lineEnd = if (nl < 0) text.length else nl
                if (lineEnd - lineStart > LARGE_LINE) {
                    tokens.add(SyntaxToken(lineStart, lineEnd, "text"))
                } else {
                    val list = ArrayList<SyntaxToken>()
                    scanRange(text, lineStart, lineEnd, rules, keywords, word, list, state, 0)
                    tokens.addAll(list)
                }
                if (nl < 0) break
                lineStart = nl + 1
            }
            initial.quote = state.quote
            initial.blockCommentRule = state.blockCommentRule
            tokens.filter { it.start >= 0 && it.start < it.end && it.end <= text.length }.sortedBy { it.start }
        }.getOrElse { emptyList() }
    }

    private fun scanRange(
        text: String, lo: Int, hi: Int, rules: List<Rule>, keywords: Set<String>,
        word: Pattern, out: MutableList<SyntaxToken>, state: ScanState, depth: Int
    ) {
        if (lo >= hi || depth > MAX_DEPTH) return
        var pos = lo
        state.blockCommentRule?.let { rule ->
            val close = rule.close
            if (close != null) {
                val m = close.matcher(text).region(pos, hi).useAnchoringBounds(false)
                if (m.find()) {
                    val stop = m.end()
                    out.add(SyntaxToken(pos, stop, "comment"))
                    state.blockCommentRule = null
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
                if (depth == 0 && r.scope == "keyword" && r.children.isEmpty()) continue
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
                }
            } else if (best.single) {
                quoteChar = when { best.open.pattern().contains("\"") -> '"'; best.open.pattern().contains("'") -> '\''; else -> null }
            }
            out.add(SyntaxToken(bestStart, end, best.scope))
            if (quoteChar != null) {
                // 让下一行延续单行字符串状态；具体是否结束由后续扫描判断
                state.quote = if (text.substring(bestStart, end).count { it == quoteChar } % 2 == 1) quoteChar else null
            }
            if (best.children.isNotEmpty() && bestEnd < innerEnd && depth < MAX_DEPTH)
                scanRange(text, bestEnd, innerEnd, rules, keywords, word, out, state, depth + 1)
            pos = end
        }
    }
}
private val syntaxPalette = mapOf(
    "keyword" to (0xff7c3aed to 0xffc4a7ff), "string" to (0xff126c42 to 0xff9cdb9b),
    "comment" to (0xff657386 to 0xff95a5b8), "number" to (0xffad4800 to 0xffffb779),
    "meta" to (0xff0059ad to 0xff80bbff), "error" to (0xffbe1534 to 0xffff8398),
    "id" to (0xff006c7c to 0xff6dd9e8), "text" to (0xff202733 to 0xffe2e8f0)
)

fun renderSyntaxTokens(text: String, plugin: SyntaxPlugin, tokens: List<SyntaxToken>, isDark: Boolean): AnnotatedString {
    val out = AnnotatedString.Builder(text)
    val styles = hashMapOf<String, SpanStyle>()
    fun style(scope: String) = styles.getOrPut(scope) {
        val pair = syntaxPalette[scope.lowercase()] ?: syntaxPalette.getValue("text")
        val argb = runCatching { plugin.colorMap[scope] }.getOrNull() ?: (if (isDark) pair.second else pair.first).toInt()
        SpanStyle(color = Color(argb))
    }
    if (text.isNotEmpty()) out.addStyle(style("text"), 0, text.length)
    for (t in tokens) {
        val a = t.start.coerceIn(0, text.length); val b = t.end.coerceIn(0, text.length)
        if (a < b) out.addStyle(style(t.scope), a, b)
    }
    return out.toAnnotatedString()
}

private fun styleFor(plugin: SyntaxPlugin, fallback: Map<String, Color>, scope: String): SpanStyle {
    val key = scope.lowercase()
    val custom = runCatching { plugin.colorMap[key] ?: plugin.colorMap[scope] }.getOrNull()
    if (custom != null) return runCatching { SpanStyle(color = Color(custom)) }.getOrDefault(SpanStyle())
    val base = fallback[key] ?: key.substringBefore('.').let { fallback[it] }
        ?: syntaxPalette[key.substringBefore('.')]?.let { Color(it.first) } ?: Color.Black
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
    fun parseFromJson(raw: String): SyntaxPlugin? = com.suibian.sunfile.ui.editor.parseFromJson(raw)
    fun parseFromMtsx(raw: String): SyntaxPlugin? = com.suibian.sunfile.ui.editor.parseFromMtsx(raw)
    private fun parseFile(name: String, read: () -> String): SyntaxPlugin? = runCatching {
        when (name.substringAfterLast('.', "").lowercase()) {
            "json" -> parseFromJson(read())
            "mtsx" -> parseFromMtsx(read())
            else -> null
        }
    }.getOrNull()

    private fun categoryOf(p: SyntaxPlugin): Int = when {
        p.id.contains("builtin", true) || p.id.contains("built", true) -> 0
        p.id.contains("color", true) || p.name.contains("color", true) -> 1
        else -> 2
    }

    private fun expandIncludes(p: SyntaxPlugin, all: List<SyntaxPlugin>): SyntaxPlugin {
        val byId = all.associateBy { it.id }
        val defs = p.defines.toMutableMap()
        for (other in all) for ((k, v) in other.defines) if (k !in defs) defs[k] = v
        return p.copy(defines = defs)
    }

    // builtins -> colors -> define；先整份解析并去重，再一次性发布索引，加载期间不会看到半成品。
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
            installSample(context)
            userDir(context).listFiles()?.sortedBy { it.name }?.forEach { file ->
                if (file.isFile) sources.add(file.name to { parseFile(file.name) { file.readText() } })
            }
        }
        runCatching {
            context.assets.list(DIR)?.sorted()?.forEach { name ->
                sources.add(name to { parseFile(name) { context.assets.open("$DIR/$name").bufferedReader().use { it.readText() } } })
            }
        }
        val parsed = sources.mapNotNull { it.second() }
        // 启动一次性排序：builtins → colors → 其它语法。若仅按资源顺序，先解析依赖方会失败。
        val ordered = parsed.sortedWith(compareBy({ categoryOf(it) }, { it.id }))
        ordered.forEach { register(it) }
        // 二次解析：include/defines 可能来自后加载的 colors/其它插件
        ordered.forEach { p ->
            if (p.defines.isEmpty() && p.patterns.isEmpty()) return@forEach
            val expanded = expandIncludes(p, parsed)
            if (expanded !== p) register(expanded)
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
                        obj.str("source") != null -> parseFile("syntax." + (obj.str("format") ?: "json")) { obj.getString("source") }
                        else -> { obj.put("id", id).put("name", name); parseFromJson(obj.toString()) }
                    }
                }.getOrNull()
            })
        }
    }

    private fun installSample(context: Context) {
        runCatching {
            val dir = userDir(context)
            if (dir.listFiles()?.isEmpty() != true) return@runCatching
            File(dir, "toml.json").writeText("""
                {
                  "id":"toml", "name":"TOML", "extensions":["toml","lock"],
                  "keywords":["true","false","table","array","key","value","datetime"],
                  "lineComment":"#", "caseInsensitive":false,
                  "defines":{"values":[{"builtin":"JAVA_QUOTED_STRING"},{"builtin":"JAVA_NUMBER"}]},
                  "patterns":[{"include":"values"}], "colorMap":{"number":"#b45309"}
                }
            """.trimIndent())
            File(dir, "README.txt").writeText("""
                语法插件：放入 UTF-8 的 .json 或 .mtsx 后重新加载插件。
                JSON 示例见 toml.json。patterns 支持 match、start/end、contains、scope、include、builtin。
                加载优先级：已启用插件包 > 用户目录 > assets。
            """.trimIndent())
        }
    }
}

/** 分片转换器：后台线程分词，过时结果取消，不堆积任务。 */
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
        "keyword" to base.keyword, "string" to base.string, "comment" to base.comment,
        "number" to base.number, "annotation" to base.annotation, "meta" to base.annotation,
        "tag" to base.tag, "meta.tag" to base.tag, "function" to base.function, "type" to base.type,
        "property" to base.property, "literal" to base.literal, "operator" to base.operator,
        "punctuation" to base.punctuation, "variable" to base.variable, "id" to base.variable,
        "heading" to base.heading, "link" to base.link, "text" to base.function
    )
    private val rendered = mutableStateOf<AnnotatedString?>(null)
    private val requested = AtomicReference<String?>(null)
    private val cancel = AtomicReference<CancellationToken?>()
    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        if (requested.getAndSet(raw) != raw) {
            cancel.getAndSet(null)?.cancel()
            if (raw.isNotEmpty()) schedule(raw)
        }
        val out = rendered.value
        return TransformedText(if (out != null && out.text == raw) out else text, OffsetMapping.Identity)
    }
    private fun schedule(raw: String) {
        val token = CancellationToken()
        cancel.set(token)
        tokenPool.execute(Runnable {
            if (token.isCancelled() || onMain()) return@Runnable
            val result = runCatching {
                val tokens = engine.tokenize(raw, token)
                renderSyntaxTokensV2(raw, engine.lastPlugin, tokens, fallback)
            }.getOrElse { AnnotatedString(raw) }
            if (!token.isCancelled() && requested.get() == raw) {
                Handler(Looper.getMainLooper()).post(Runnable {
                    if (requested.get() == raw) { rendered.value = result; readyTick.onReady() }
                })
            }
        })
    }
}
private object readyTick {
    val value = mutableStateOf(0L)
    fun onReady() { value.compilerStateUpdate() }
}

private fun androidx.compose.runtime.MutableState<Long>.compilerStateUpdate() {
    value = value + 1L
}

/** 增量/分片引擎：保留片尾字符串、块注释、块规则状态，偏移统一为全文坐标；未改片直接复用。 */
class IncrementalHighlighter(private val plugin: SyntaxPlugin) {
    val lastPlugin: SyntaxPlugin get() = plugin
    private var lastText: String = ""
    private var lastTokens: List<SyntaxToken> = emptyList()
    private var lastPieces: List<Triple<Int, Int, String>> = emptyList()
    private var lastRanges: List<List<SyntaxToken>> = emptyList()
    private var lastStates: List<String> = emptyList()

    fun tokenize(text: String, token: CancellationToken = CancellationToken()): List<SyntaxToken> {
        if (onMain() || text === lastText) return lastTokens
        if (token.isCancelled()) return lastTokens
        val pieces = splitPieces(text)
        val old = if (lastText.isNotEmpty() && lastPieces.size == pieces.size) lastPieces else null
        val tokens = ArrayList<SyntaxToken>()
        val ranges = ArrayList<List<SyntaxToken>>()
        val states = ArrayList<String>()
        var state = SyntaxTokenizer.PieceState()
        for (i in pieces.indices) {
            if (token.isCancelled()) return lastTokens
            val (start, end, key) = pieces[i]
            val prefixState = state.key()
            if (old != null && old[i] == pieces[i] && lastStates.getOrNull(i) == prefixState) {
                val copy = lastRanges.getOrNull(i)
                if (copy != null) {
                    tokens.addAll(copy)
                    ranges.add(copy)
                    state.apply(lastStates.getOrNull(i + 1) ?: prefixState)
                    states.add(state.key())
                    continue
                }
            }
            val lineStart = text.lastIndexOf('\n', start - 1) + 1
            val nextNl = text.indexOf('\n', end).let { if (it < 0) text.length else it }
            val lineLimitHit = nextNl - lineStart > LARGE_LINE
            val part = if (lineLimitHit) listOf(SyntaxToken(0, end - start, "text")) else SyntaxTokenizer.tokenize(text.substring(start, end), plugin, state)
            for (t in part) tokens.add(SyntaxToken(t.start + start, t.end + start, t.scope))
            ranges.add(part)
            states.add(state.key())
        }
        lastText = text
        lastPieces = pieces
        lastTokens = tokens.filter { it.start >= 0 && it.start < it.end && it.end <= text.length }.sortedBy { it.start }
        lastRanges = ranges
        lastStates = states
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
    keyword = Color(0xff7c3aed), string = Color(0xff126c42), comment = Color(0xff657386), number = Color(0xffad4800),
    annotation = Color(0xff0059ad), tag = Color(0xff006c7c)
)
private fun darkColors(): CodeColors = CodeColors(
    keyword = Color(0xffc4a7ff), string = Color(0xff9cdb9b), comment = Color(0xff95a5b8), number = Color(0xffffb779),
    annotation = Color(0xff80bbff), tag = Color(0xff6dd9e8)
)
