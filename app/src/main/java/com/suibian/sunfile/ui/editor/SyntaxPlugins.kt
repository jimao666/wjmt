package com.suibian.sunfile.ui.editor

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import app.cash.quickjs.QuickJs
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.regex.Pattern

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
private val tokenPool = Executors.newFixedThreadPool(2)
private val pluginPool = Executors.newSingleThreadExecutor()
private fun onMain() = Looper.myLooper() == Looper.getMainLooper()
private fun SyntaxToken.validFor(size: Int) = start >= 0 && start < end && end <= size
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
    o.optJSONObject("defines")?.let { d ->
        for (key in d.keys()) defines[key] = parseRules(d.opt(key), 0)
    }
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

// 每次创建独立 JS 上下文，不注册 Java 对象、模块加载器或 IO。仅加载可信来源；本绑定不提供硬超时。
private val mtGlue = """
(function(source) {
  'use strict';
  function list(x) { return x == null ? [] : Array.isArray(x) ? x : [x]; }
  function keywordsToRegex(...args) {
    const words = [].concat(...args).filter(x=>typeof x==='string').flatMap(x=>x.split(/[\s,|]+/)).filter(Boolean);
    const escaped = words.sort((a,b)=>b.length-a.length).map(w=>w.replace(/[.*+?^${'$'}{}()|[\]\\]/g,'\\${'$'}&'));
    return escaped.length ? '\\b(?:'+escaped.join('|')+')\\b' : '(?!)';
  }
  function rx(x) {
    if (x instanceof RegExp) {
      const flags = (x.ignoreCase?'i':'')+(x.multiline?'m':'')+(x.dotAll?'s':'');
      return flags ? '(?'+flags+':'+x.source+')' : x.source;
    }
    if (x && typeof x==='object') return rx(x.match);
    return typeof x==='string' ? x.replace(/^#(\w+)#${'$'}/,'__BUILTIN__${'$'}1') : undefined;
  }
  function rules(xs, depth=0) {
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
    caseInsensitive:!!(p.ignoreCase||p.caseInsensitive),patterns:rules(p.contains||p.patterns),keywords:p.keywords,
    defines:Object.create(null),colorMap:Object.create(null),lineComment:p.lineComment,blockStart:p.blockStart,blockEnd:p.blockEnd};
  for (const c of list(p.comment)) {
    if (c.endsWith && typeof c!=='string') {out.blockStart=rx(c.startsWith);out.blockEnd=rx(c.endsWith);}
    else out.lineComment=rx(typeof c==='string'?c:c.startsWith);
  }
  for (const k of Object.keys(p.defines||{})) out.defines[k]=rules(p.defines[k]);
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
    // 同步入口在 UI 线程不等待 JS；管理器会在后台加载，直接调用时可使用异步入口。
    if (onMain()) return@runCatching null
    val js = QuickJs.create()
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
    private data class Rule(val open: Pattern, val close: Pattern?, val scope: String,
                            val children: List<SyntaxPattern>, val single: Boolean,
                            val shield: Boolean = scope.substringBefore('.').lowercase() in setOf("comment", "string"))

    /** 同步 API 用于后台任务。界面使用下方异步转换器，不在 UI 等待 Future。 */
    fun tokenize(text: String, plugin: SyntaxPlugin): List<SyntaxToken> = runCatching {
        if (onMain()) return@runCatching emptyList<SyntaxToken>()
        val tokens = ArrayList<SyntaxToken>()
        val flags = Pattern.MULTILINE or if (plugin.caseInsensitive) (Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE) else 0
        fun compile(s: String) = runCatching { Pattern.compile(s, flags) }.getOrNull()
        val keywords = plugin.keywords.map { if (plugin.caseInsensitive) it.lowercase() else it }.toHashSet()
        val word = Pattern.compile("[\\p{L}\\p{N}_]+")
        val cache = java.util.IdentityHashMap<List<SyntaxPattern>, List<Rule>>()
        fun expand(patterns: List<SyntaxPattern>): List<Rule> {
            cache[patterns]?.let { return it }
            val result = ArrayList<Rule>()
            val path = hashSetOf<String>()
            var budget = 4096
            fun visit(xs: List<SyntaxPattern>, depth: Int) {
                if (depth > MAX_DEPTH) return
                for (x in xs) {
                    if (--budget < 0) break
                    val ref = x.include
                    if (ref != null) {
                        val key = if (ref in plugin.defines) ref else ref.removePrefix("#")
                        if (path.add(key)) {
                            visit(plugin.defines[key].orEmpty(), depth + 1)
                            path.remove(key)
                        }
                        continue
                    }
                    val p = if (x.builtin != null) SyntaxBuiltin[x.builtin] ?: continue else x
                    val single = p.match != null
                    val open = p.match ?: p.start
                    if (open == null) { visit(p.contains, depth + 1); continue }
                    val close = if (single) null else compile(p.end ?: continue) ?: continue
                    result.add(Rule(compile(open) ?: continue, close, x.scope.ifBlank { p.scope.ifBlank { "text" } }, p.contains, single, p === SyntaxBuiltin.JAVA_QUOTED_STRING ||
                        x.scope.ifBlank { p.scope }.substringBefore('.').lowercase() in setOf("comment", "string")))
                }
            }
            visit(patterns, 0)
            cache[patterns] = result
            return result
        }
        val root = ArrayList<Rule>()
        if (!plugin.blockStart.isNullOrEmpty() && !plugin.blockEnd.isNullOrEmpty()) {
            root.add(Rule(Pattern.compile(Pattern.quote(plugin.blockStart)), Pattern.compile(Pattern.quote(plugin.blockEnd)), "comment", emptyList(), false))
        }
        plugin.lineComment?.takeIf { it.isNotEmpty() }?.let {
            root.add(Rule(Pattern.compile(Pattern.quote(it) + "[^\\r\\n]*"), null, "comment", emptyList(), true))
        }
        root.addAll(expand(plugin.patterns))
        fun scan(lo: Int, hi: Int, rules: List<Rule>, depth: Int) {
            if (lo >= hi || depth > MAX_DEPTH) return
            // 每条规则只向前搜索，缓存候选；相同位置优先采用声明较早的规则。
            class Candidate(val rule: Rule) {
                val matcher = rule.open.matcher(text).region(lo, hi)
                var start = -1
                var end = -1
                fun advance(pos: Int) {
                    if (start >= pos) return
                    start = hi
                    runCatching {
                        while (matcher.find()) {
                            val a = matcher.start(); val b = matcher.end()
                            if (a < pos || b <= a) continue
                            if (rule.single && (a until b).any { text[it] == '\n' || text[it] == '\r' }) continue
                            start = a; end = b; break
                        }
                    }
                }
            }
            val candidates = rules.sortedBy { if (it.shield) 0 else 1 }.map { Candidate(it) }
            fun markWords(a: Int, b: Int) {
                if (depth != 0 || keywords.isEmpty() || b <= a) return
                val m = word.matcher(text).region(a, b)
                while (m.find()) {
                    val s = m.group()
                    if ((if (plugin.caseInsensitive) s.lowercase() else s) in keywords)
                        tokens.add(SyntaxToken(m.start(), m.end(), "keyword"))
                }
            }
            var pos = lo
            while (pos < hi) {
                var best: Candidate? = null
                var first = hi
                var shieldStart = hi
                for (c in candidates) {
                    c.advance(pos)
                    if (c.rule.shield && c.start < shieldStart) shieldStart = c.start
                    // 普通规则从更早的位置起匹配时也不能吞掉后面的注释或字符串。
                    if (!c.rule.shield && c.end > shieldStart && c.start < shieldStart) continue
                    if (c.start < first) { first = c.start; best = c }
                    if (first == pos) break
                }
                markWords(pos, first)
                val hit = best ?: break
                val rule = hit.rule
                var end = hit.end
                var innerEnd = end
                if (rule.close != null) {
                    val m = rule.close.matcher(text).region(hit.end, hi).useAnchoringBounds(false)
                    val closed = runCatching { m.find() }.getOrDefault(false)
                    innerEnd = if (closed) m.start() else hi
                    end = if (closed) m.end() else hi
                }
                if (!rule.shield && end > shieldStart) {
                    end = shieldStart
                    innerEnd = minOf(innerEnd, end)
                }
                if (first < pos || first >= end || end > hi) break
                tokens.add(SyntaxToken(first, end, rule.scope))
                if (rule.children.isNotEmpty() && hit.end < innerEnd && depth < MAX_DEPTH)
                    scan(hit.end, innerEnd, expand(rule.children), depth + 1)
                pos = end
            }
        }
        scan(0, text.length, root, 0)
        tokens.filter { it.validFor(text.length) }.sortedBy { it.start }
    }.getOrElse { emptyList() }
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

/** 优先级：插件 colorMap 精确 scope > 同族 scope > 主题兜底 > 默认调色板。 */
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
        val a = t.start.coerceIn(0, text.length)
        val b = t.end.coerceIn(0, text.length)
        if (a < b) out.addStyle(style(t.scope), a, b)
    }
    return out.toAnnotatedString()
}

object SyntaxPlugins {
    private const val DIR = "plugins/syntax"
    private data class Index(val plugins: List<SyntaxPlugin>, val byExt: Map<String, SyntaxPlugin>)
    @Volatile private var index: Index? = null

    private val ready = mutableStateOf(0L)
    private var loading = false
    private var repeatLoad = false
    private val lock = Any()
    private fun request(context: Context, force: Boolean) {
        val app = context.applicationContext ?: context
        synchronized(lock) {
            if (!force && index != null) return
            if (loading) {
                if (force) repeatLoad = true
                return
            }
            loading = true
        }
        val work = Runnable {
            do {
                runCatching { load(app) }.onSuccess { next ->
                    index = next
                    Handler(Looper.getMainLooper()).post { ready.value += 1L }
                }
                val again = synchronized(lock) {
                    val more = repeatLoad
                    repeatLoad = false
                    loading = more
                    more
                }
            } while (again)
        }
        if (onMain()) pluginPool.execute(work) else work.run()
    }

    /** 主线程调用不阻塞；Compose 读取此值可在加载完成后重新查询插件。 */
    val revision: Long get() = ready.value
    fun ensureLoaded(context: Context) = request(context, false)
    fun reload(context: Context) = request(context, true)

    fun all(): List<SyntaxPlugin> = index?.plugins.orEmpty()
    fun byId(id: String?): SyntaxPlugin? = index?.plugins?.firstOrNull { it.id == id }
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

    // 同 ID 整体替换，不合并规则。包 > 用户 > 内置；同级按路径升序，先到者优先。
    private fun load(context: Context): Index {
        val result = linkedMapOf<String, SyntaxPlugin>()
        fun register(p: SyntaxPlugin?) {
            if (p != null && p.id !in result) result[p.id] = p
        }
        runCatching {
            File(context.filesDir, "plugins").listFiles()?.sortedBy { it.name }?.forEach { dir ->
                runCatching { if (dir.isDirectory && !File(dir, ".disabled").exists()) loadPackage(dir, ::register) }
            }
        }
        runCatching {
            installSample(context)
            userDir(context).listFiles()?.sortedBy { it.name }?.forEach { file ->
                if (file.isFile) register(parseFile(file.name) { file.readText() })
            }
        }
        runCatching {
            context.assets.list(DIR)?.sorted()?.forEach { name ->
                register(parseFile(name) { context.assets.open("$DIR/$name").bufferedReader().use { it.readText() } })
            }
        }
        val ext = linkedMapOf<String, SyntaxPlugin>()
        for (plugin in result.values) for (key in plugin.extensions) if (key !in ext) ext[key] = plugin
        return Index(result.values.toList(), ext)
    }

    /** syntax 支持原内联对象、相对文件路径、{file:...}、{format:...,source:...} 或以上形式的数组。 */
    private fun loadPackage(dir: File, register: (SyntaxPlugin?) -> Unit) {
        val manifest = JSONObject(File(dir, "plugin.json").readText())
        val parentId = manifest.str("id") ?: dir.name
        val entries = items(manifest.opt("syntax"))
        entries.forEachIndexed { i, entry ->
            runCatching {
                val obj = entry as? JSONObject
                val fileName = (entry as? String) ?: obj?.str("file") ?: obj?.str("path")
                val id = obj?.str("id") ?: if (entries.size == 1) parentId else "$parentId.$i"
                val name = obj?.str("name") ?: manifest.str("name") ?: id
                val plugin = when {
                    fileName != null -> {
                        val file = File(dir, fileName).canonicalFile
                        require(file.path.startsWith(dir.canonicalPath + File.separator) && file.isFile)
                        parseFile(file.name) { file.readText() }
                    }
                    obj == null -> null
                    obj.str("source") != null -> parseFile("syntax." + (obj.str("format") ?: "json")) { obj.getString("source") }
                    else -> {
                        obj.put("id", id).put("name", name)
                        parseFromJson(obj.toString())
                    }
                }
                if (plugin != null && plugin.extensions.isNotEmpty()) {
                    register(plugin.copy(id = if (entries.size == 1 || obj?.str("id") != null) id else plugin.id,
                        name = obj?.str("name") ?: manifest.str("name") ?: plugin.name))
                }
            }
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
                MT 示例：{name:['Demo','.demo'],contains:[{match:/[0-9]+/,color:'number'}]}
                MT 文件会在独立 QuickJS 环境执行，只安装可信来源的插件。
                包内 plugin.json 可写 "syntax":"rules.mtsx"、"syntax":"rules.json" 或内联原生对象。
                同 ID 或扩展名：已启用的插件包优先，其次用户目录、assets；同级按路径升序取首个。
            """.trimIndent())
        }
    }
}

/** 每个转换器独立持有主题和结果。主题改变时创建新实例，不复用旧主题的分词。 */
fun syntaxTokenTransformation(plugin: SyntaxPlugin, isDark: Boolean): VisualTransformation =
    syntaxTokenTransformation(plugin, CodeColors.of(if (isDark) darkPalette else lightPalette))

internal val lightPalette: Map<String, Color> = syntaxPalette.mapValues { Color(it.value.first) }
internal val darkPalette: Map<String, Color> = syntaxPalette.mapValues { Color(it.value.second) }

/** 兼容旧调用：直接用 CodeColors 作为未显式配色 scope 的兜底。 */
fun syntaxTokenTransformation(
    plugin: SyntaxPlugin,
    base: CodeColors
): VisualTransformation = AsyncSyntaxTransformation(plugin, mapOf(
    "keyword" to base.keyword, "string" to base.string, "comment" to base.comment,
    "number" to base.number, "annotation" to base.annotation, "meta" to base.annotation,
    "tag" to base.tag, "meta.tag" to base.tag, "function" to base.function, "type" to base.type,
    "property" to base.property, "literal" to base.literal, "operator" to base.operator,
    "punctuation" to base.punctuation, "variable" to base.variable, "id" to base.variable,
    "heading" to base.heading, "link" to base.link, "text" to base.function
))

private class AsyncSyntaxTransformation(
    private val plugin: SyntaxPlugin,
    private val fallback: Map<String, Color>
) : VisualTransformation {
    private val main = Handler(Looper.getMainLooper())
    private val rendered = mutableStateOf<AnnotatedString?>(null)
    private val requested = AtomicReference<String?>(null)
    private val pending = AtomicReference<String?>(null)
    private val running = java.util.concurrent.atomic.AtomicBoolean(false)

    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        val prev = requested.getAndSet(raw)
        // 首次直接显示原文，避免未着色文本闪一帧；之后保留上一帧着色直到新结果就绪。
        val immediate = if (prev == null) text else rendered.value?.takeIf { it.text == raw } ?: text
        if (prev != raw) {
            if (raw.isNotEmpty() && rendered.value?.text != raw) {
                pending.set(raw)
                schedule()
            } else pending.set(null)
        }
        return TransformedText(immediate, OffsetMapping.Identity)
    }

    // 输入连续变化只保留最新请求；过期结果绝不套用到新文本。
    private fun schedule() {
        if (!running.compareAndSet(false, true)) return
        tokenPool.execute {
            try {
                val raw = pending.getAndSet(null) ?: return@execute
                val result = runCatching {
                    val tokens = SyntaxTokenizer.tokenize(raw, plugin)
                    renderSyntaxTokensV2(raw, plugin, tokens, fallback)
                }.getOrElse { AnnotatedString(raw) }
                if (requested.get() == raw) main.post {
                    if (requested.get() == raw) rendered.value = result
                }
            } finally {
                running.set(false)
                if (pending.get() != null) schedule()
            }
        }
    }
}

/*
app/build.gradle.kts（仓库需要 mavenCentral()）
 dependencies {
     implementation("app.cash.quickjs:quickjs-android:0.9.2")
 }
 原指定 com.hippo.quickjs.android:quickjs-android:0.22.0 在 Maven Central 未查到，
 本文件使用 app.cash.quickjs.QuickJs；不要把这两个坐标当成相同 API 直接互换。

调用示例（同步分词必须在后台线程调用；主线程首次加载异步返回）：
fun highlightFile(context: Context, fileName: String, text: String, dark: Boolean): AnnotatedString {
    SyntaxPlugins.ensureLoaded(context)
    val plugin = SyntaxPlugins.specFor(fileName) ?: return AnnotatedString(text)
    val tokens = SyntaxTokenizer.tokenize(text, plugin)
    return renderSyntaxTokens(text, plugin, tokens, dark)
}
// val highlighted = highlightFile(context, "settings.toml", "key = 42", false)
// 安装或移除插件后：SyntaxPlugins.reload(context)
// BasicTextField 的 visualTransformation 可用 syntaxTokenTransformation(plugin, isDark)。
*/
