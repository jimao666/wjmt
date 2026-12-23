package com.suibian.sunfile.ui.editor

/** Data-only MT syntax reader. No JavaScript, reflection, or plugin code is executed. */
object MtsxDsl {
    private data class V(val kind: String, val text: String = "", val children: List<V> = emptyList(), val fields: List<Pair<String, V>> = emptyList()) {
        operator fun get(key: String) = fields.lastOrNull { it.first == key }?.second
        fun list(): List<V> = if (kind == "list") children else listOf(this)
    }
    private data class T(val kind: String, val text: String)
    private class Reader(private val source: String) {
        private var pos = 0
        private var count = 0
        private var look: T? = null
        private fun token(): T {
            while (pos < source.length) {
                if (source[pos].isWhitespace() || source[pos] == '\uFEFF') { pos++; continue }
                if (source.startsWith("//", pos)) { pos = source.indexOf('\n', pos).let { if (it < 0) source.length else it }; continue }
                break
            }
            if (pos == source.length) return T("eof", "")
            require(++count < 300_000) { "Too many MT tokens" }
            val c = source[pos++]
            if (c == '"' || c == '\'') {
                val out = StringBuilder()
                while (pos < source.length) {
                    val x = source[pos++]
                    if (x == c) return T("str", out.toString())
                    if (x != '\\') out.append(x) else {
                        require(pos < source.length)
                        when (val e = source[pos++]) {
                            'n' -> out.append('\n'); 'r' -> out.append('\r'); 't' -> out.append('\t')
                            'b' -> out.append('\b'); 'f' -> out.append('\u000c')
                            'u' -> { require(pos + 4 <= source.length); out.append(source.substring(pos, pos + 4).toInt(16).toChar()); pos += 4 }
                            '\\', '"', '\'' -> out.append(e)
                            else -> out.append('\\').append(e)
                        }
                    }
                }
                error("Unterminated MT string")
            }
            if (c == '/') {
                val start = pos
                var inClass = false
                while (pos < source.length) {
                    when (source[pos++]) {
                        '\\' -> { require(pos < source.length); pos++ }
                        '[' -> inClass = true
                        ']' -> inClass = false
                        '/' -> if (!inClass) {
                            val body = source.substring(start, pos - 1)
                            val flags = StringBuilder()
                            while (pos < source.length && source[pos] in "gimsuy") {
                                val f = source[pos++]; if (f in "ims" && f !in flags) flags.append(f)
                            }
                            return T("regex", if (flags.isEmpty()) body else "(?$flags:$body)")
                        }
                    }
                }
                error("Unterminated MT regex")
            }
            if (c == '#') {
                val start = pos
                while (pos < source.length && (source[pos].isLetterOrDigit() || source[pos] == '_')) pos++
                val name = source.substring(start, pos)
                if (pos < source.length && source[pos] == '#') { pos++; return T("builtin", name) }
                require(name.length in listOf(3, 4, 6, 8) && name.all { it.digitToIntOrNull(16) != null })
                return T("color", "#$name")
            }
            if (c.isLetterOrDigit() || c == '_' || c == '$') {
                val start = pos - 1
                while (pos < source.length && (source[pos].isLetterOrDigit() || source[pos] in "_$")) pos++
                return T("word", source.substring(start, pos))
            }
            return T("punct", c.toString())
        }
        private fun peek(): T = look ?: token().also { look = it }
        private fun take(): T = peek().also { look = null }
        private fun at(s: String) = peek().kind == "punct" && peek().text == s
        private fun expect(s: String) { require(at(s)) { "Expected '$s', got ${peek()}" }; take() }
        fun all(): List<V> {
            val out = ArrayList<V>()
            while (peek().kind != "eof") {
                if (at(",") || at(";")) { take(); continue }
                // Font-style markers in the global colors table are metadata.
                if (at("@")) { take(); require(take().kind == "word"); continue }
                out.add(expression(0))
            }
            return out
        }
        private fun expression(depth: Int): V {
            require(depth <= 128) { "MT nesting limit" }
            val first = primary(depth + 1)
            if (!at("+")) return first
            val parts = arrayListOf(first)
            while (at("+")) { take(); parts.add(primary(depth + 1)) }
            return V("concat", children = parts)
        }
        private fun primary(depth: Int): V {
            require(depth <= 128)
            if (at("{") || at("[")) {
                val open = take().text; val close = if (open == "{") "}" else "]"
                val fields = ArrayList<Pair<String, V>>(); val values = ArrayList<V>()
                while (!at(close)) {
                    require(peek().kind != "eof") { "Unterminated MT container" }
                    if (at(",")) { take(); continue }
                    val value = expression(depth + 1)
                    when {
                        at(":") -> { take(); fields.add(value.text to expression(depth + 1)) }
                        at(">") -> { take(); values.add(V("alias", value.text, children = listOf(primary(depth + 1)))) }
                        else -> values.add(value)
                    }
                }
                expect(close)
                // A brace collection of anonymous rules (contains: {{...}{...}}) is a list.
                return if (fields.isNotEmpty()) V("obj", children = values, fields = fields) else V("list", children = values)
            }
            val t = take()
            require(t.kind in setOf("str", "regex", "builtin", "color", "word")) { "Unexpected MT token $t" }
            if (t.kind == "word" && at("(")) {
                require(t.text in setOf("include", "keywordsToRegex")) { "Unsupported MT function ${t.text}" }
                take(); val args = ArrayList<V>()
                while (!at(")")) {
                    require(peek().kind != "eof")
                    if (at(",")) take() else args.add(expression(depth + 1))
                }
                expect(")")
                return V("call", t.text, args)
            }
            return V(t.kind, t.text)
        }
    }

    fun parse(raw: String): SyntaxPlugin? = runCatching {
        require(raw.length <= 2_000_000)
        val roots = Reader(raw).all()
        val documents = roots.filter { it.kind == "obj" }
        val main = documents.firstOrNull { doc ->
            doc["name"]?.let { it.kind == "list" || it.kind == "str" || it.kind == "concat" } == true
        }
        val defs = linkedMapOf<String, V>()
        for (doc in documents) {
            if (doc["name"]?.kind == "builtin") defs[doc["name"]!!.text] = doc["contains"] ?: V("list")
            doc["defines"]?.fields?.forEach { (key, value) -> defs[key] = value }
        }
        fun regex(v: V?, path: Set<String> = emptySet()): String? {
            // include 展开深度即引用链长度；超过 32 层视为循环/异常引用。
            if (v == null || path.size > 32) return null
            val result = when (v.kind) {
                "str", "regex", "word" -> v.text
                "concat" -> v.children.map { regex(it, path) ?: return null }.joinToString("")
                "obj" -> regex(v["match"], path)
                "call" -> when (v.text) {
                    "include" -> {
                        val key = v.children.firstOrNull()?.text ?: return null
                        if (key in path) return null
                        regex(defs[key], path + key)
                    }
                    "keywordsToRegex" -> {
                        val words = v.children.mapNotNull { regex(it, path) }.flatMap { it.split(Regex("[\\s,|]+")) }.filter { it.isNotEmpty() }.distinct().sortedByDescending { it.length }
                        if (words.isEmpty()) "(?!)" else "\\b(?:" + words.joinToString("|") { java.util.regex.Pattern.quote(it) } + ")\\b"
                    }
                    else -> null
                }
                else -> null
            }
            return result?.takeIf { it.length <= 100_000 }
        }
        fun literalText(v: V?): String? = when (v?.kind) {
            "str", "regex", "word" -> v.text
            "concat" -> {
                val sb = StringBuilder()
                var ok = true
                for (c in v.children) {
                    val t = literalText(c)
                    if (t == null) { ok = false; break }
                    sb.append(t)
                }
                if (ok) sb.toString() else null
            }
            else -> null
        }
        fun keywordsOf(v: V?, depth: Int = 0): List<String>? {
            if (v == null || depth > 8) return null
            return when (v.kind) {
                "call" -> if (v.text == "keywordsToRegex") {
                    val parts = v.children.map { literalText(it) ?: return null }
                    parts.flatMap { it.split(Regex("[\\s,|]+")) }.filter { it.isNotEmpty() }.distinct().sortedByDescending { it.length }
                } else null
                "concat" -> if (v.children.size == 1) keywordsOf(v.children[0], depth + 1) else null
                "obj" -> keywordsOf(v["match"], depth + 1)
                else -> null
            }
        }
        fun number(v: V): String {
            val modes = v["number"]!!.text.split('|').toSet()
            val sep = if ("_" in modes) "_?" else ""
            fun digits(chars: String) = "[$chars](?:$sep[$chars])*"
            val dec = digits("0-9"); val hex = digits("0-9a-fA-F")
            val forms = arrayListOf<String>()
            if ("2" in modes) forms.add("0[bB]" + digits("01"))
            if ("8" in modes) forms.add("0[0-7]+")
            if ("16" in modes) forms.add("0[xX]$hex" + if ("P" in modes) "(?:\\.$hex)?(?:[pP][+-]?$dec)?" else "")
            if ("10" in modes || "F" in modes) {
                val mantissa = if ("F" in modes) "(?:$dec(?:\\.(?:$dec)?)?|\\.$dec)" else dec
                forms.add(mantissa + if ("E" in modes) "(?:[eE][+-]?$dec)?" else "")
            }
            val suffixes = listOfNotNull(v["iSuffixes"], v["fSuffixes"]).flatMap { it.text.split('|') }.filter { it.isNotEmpty() }
            val suffix = if (suffixes.isEmpty()) "" else "(?:" + suffixes.sortedByDescending { it.length }.joinToString("|") { java.util.regex.Pattern.quote(it) } + ")?"
            return "(?<![\\w.])(?:" + forms.ifEmpty { listOf(dec) }.joinToString("|") + ")$suffix(?!\\w)"
        }
        fun rules(v: V?, depth: Int = 0): List<SyntaxPattern> {
            // MT 样本最多 3 层嵌套；限制到 24 层足够，防止恶意/损坏文件导致栈溢出。
            if (v == null || depth > 24) return emptyList()
            if (v.kind == "list") return v.children.flatMap { rules(it, depth + 1) }
            if (v.kind == "builtin") return listOf(SyntaxPattern(builtin = v.text))
            if (v.kind != "obj") return regex(v)?.let { listOf(SyntaxPattern(match = it)) }.orEmpty()
            val scope = v["scope"]?.text ?: v["color"]?.text ?: v["0"]?.text.orEmpty()
            val builtin = v["builtin"]?.text
            val include = v["include"]?.text
            val groupV = v["group"]
            val group = when {
                groupV == null -> null
                groupV.kind == "str" || groupV.kind == "word" -> groupV.text.takeIf { it.isNotBlank() }
                else -> null
            }
            // 内联 group（对象/列表）展开为普通 contains；命名 group 保留 key 交给分词器走 defines。
            val inlineGroupContains = if (group == null && groupV != null && (groupV.kind == "obj" || groupV.kind == "list")) rules(groupV, depth + 1) else emptyList()
            val numberField = v["number"]
            val matchV = v["match"]
            val keywords = if (numberField == null) keywordsOf(matchV) else null
            val match = if (numberField != null) number(v) else regex(matchV)
            val finalScope = if (numberField != null && scope.isEmpty()) "number" else scope
            return listOf(SyntaxPattern(
                match = match,
                start = regex(v["start"]),
                end = regex(v["end"]),
                scope = finalScope,
                builtin = builtin,
                include = include,
                group = group,
                number = numberField != null,
                keywords = keywords,
                contains = inlineGroupContains + rules(v["contains"] ?: v["patterns"], depth + 1)
            ))
        }
        val colors = linkedMapOf<String, Int>(); val aliases = linkedMapOf<String, String>()
        fun readColors(values: List<V>) {
            var i = 0
            while (i < values.size) {
                val name = values[i++]
                if (name.kind == "alias") { aliases[name.text] = name.children.first().text; continue }
                if (name.kind != "str") continue
                if (i < values.size && values[i].kind == "color") {
                    val raw = values[i++].text.drop(1)
                    val hex = when (raw.length) {
                        3, 4 -> raw.map { "$it$it" }.joinToString("")
                        6, 8 -> raw
                        1, 2 -> "$raw$raw$raw".let { rgb -> if (raw.length == 1) rgb + "ff" else rgb }
                        else -> "$raw$raw$raw".take(6)
                    }.let { h -> if (h.length == 6) "ff$h" else h }
                    runCatching { colors[name.text] = hex.toLong(16).toInt() }
                    if (i < values.size && values[i].kind == "color") i++ // Existing model exposes only the light variant.
                }
            }
        }
        if (documents.isEmpty()) readColors(roots) else documents.forEach { readColors(it["colors"]?.children.orEmpty()) }
        repeat(aliases.size) { for ((name, target) in aliases) colors[target]?.let { colors[name] = it } }
        val names = main?.get("name")?.list().orEmpty().map { it.text }
        val title = names.firstOrNull()?.takeIf { it.isNotBlank() } ?: if (documents.isEmpty()) "MT colors" else "MT builtins"
        val id = main?.get("id")?.text ?: title.lowercase().replace(Regex("\\s+"), "_")
        val comments = main?.fields.orEmpty().filter { it.first == "comment" }.map { it.second }
        val line = comments.lastOrNull { it["endsWith"] == null }?.get("startsWith")?.text
        val block = comments.lastOrNull { it["endsWith"] != null }
        SyntaxPlugin(id, title, (main?.get("extensions")?.list()?.map { it.text } ?: names.drop(1)).map { it.removePrefix("*.").trimStart('.').lowercase() }, emptySet(),
            line, block?.get("startsWith")?.text, block?.get("endsWith")?.text, main?.get("ignoreCase")?.text == "true" || main?.get("caseInsensitive")?.text == "true",
            if (main?.get("name")?.kind == "builtin") emptyList() else rules(main?.get("contains") ?: main?.get("patterns")),
            defs.mapValues { rules(it.value) }, colors)
    }.getOrNull()
}
