package com.suibian.sunfile.ui.editor

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 用户语法插件。
 *
 * 一个插件就是一个 JSON：扩展名、关键字、注释符号。
 * 放在外部目录的 plugins/syntax 下，重启编辑器后生效；
 * 首次运行会写一份 toml.json 当样例，照抄改名字即可加语言。
 */
data class SyntaxPlugin(
    val id: String,
    val name: String,
    val extensions: List<String>,
    val keywords: Set<String>,
    val lineComment: String?,
    val blockStart: String?,
    val blockEnd: String?,
    val caseInsensitive: Boolean
)

object SyntaxPlugins {

    private const val DIR = "plugins/syntax"

    @Volatile
    private var loaded = false

    private var plugins: List<SyntaxPlugin> = emptyList()
    private var byExt: Map<String, SyntaxPlugin> = emptyMap()

    fun ensureLoaded(context: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            val result = LinkedHashMap<String, SyntaxPlugin>()
            runCatching {
                context.assets.list(DIR)?.forEach { name ->
                    if (!name.endsWith(".json")) return@forEach
                    context.assets.open("$DIR/$name").bufferedReader().use {
                        parse(it.readText())?.let { p -> result[p.id] = p }
                    }
                }
            }
            userDir(context).listFiles()?.forEach { f ->
                if (!f.name.endsWith(".json")) return@forEach
                runCatching {
                    f.bufferedReader().use { parse(it.readText())?.let { p -> result[p.id] = p } }
                }
            }
            // 统一插件清单：plugin.json 里的 syntax 段并入语法表，
            // 装一个插件就能同时带来动作与新语言，不用再去另一个目录放 JSON
            runCatching {
                File(context.filesDir, "plugins").listFiles { f -> f.isDirectory }?.forEach { dir ->
                    if (File(dir, ".disabled").exists()) return@forEach
                    val manifest = File(dir, "plugin.json")
                    if (!manifest.exists()) return@forEach
                    val o = JSONObject(manifest.readText())
                    val syn = o.optJSONObject("syntax") ?: return@forEach
                    val id = o.optString("id").ifBlank { dir.name }
                    val exts = ArrayList<String>()
                    (syn.opt("extensions") as? JSONArray)?.let { arr ->
                        for (i in 0 until arr.length()) exts.add(arr.optString(i))
                    }
                    if (exts.isEmpty()) return@forEach
                    val keywords = HashSet<String>()
                    (syn.opt("keywords") as? JSONArray)?.let { arr ->
                        for (i in 0 until arr.length()) keywords.add(arr.optString(i))
                    }
                    result[id] = SyntaxPlugin(
                        id = id,
                        name = o.optString("name", id),
                        extensions = exts,
                        keywords = keywords,
                        lineComment = syn.optString("lineComment").ifBlank { null },
                        blockStart = syn.optString("blockStart").ifBlank { null },
                        blockEnd = syn.optString("blockEnd").ifBlank { null },
                        caseInsensitive = syn.optBoolean("caseInsensitive", false)
                    )
                }
            }
            plugins = result.values.toList()
            byExt = result.values.flatMap { p -> p.extensions.map { it.lowercase() to p } }.toMap()
            loaded = true
            installSample(context)
        }
    }

    fun all(): List<SyntaxPlugin> = plugins

    /** 插件安装 / 删除 / 启停后重新扫描，编辑器立刻能用上新语言 */
    fun reload(context: Context) {
        synchronized(this) {
            loaded = false
            plugins = emptyList()
            byExt = emptyMap()
        }
        ensureLoaded(context)
    }

    fun byId(id: String?): SyntaxPlugin? = plugins.firstOrNull { it.id == id }

    fun specFor(fileName: String): SyntaxPlugin? {
        if (!loaded) return null
        val lower = fileName.lowercase()
        return byExt[lower.substringAfterLast('.', "")]
    }

    fun userDir(context: Context): File {
        val base = context.getExternalFilesDir(null) ?: context.filesDir
        return File(base, DIR).apply { if (!exists()) mkdirs() }
    }

    /** 只在目录为空时写入样例，避免覆盖用户改过的文件 */
    private fun installSample(context: Context) {
        runCatching {
            val dir = userDir(context)
            if (dir.listFiles()?.isNotEmpty() == true) return
            File(dir, "toml.json").writeText(
                """
                {
                  "id": "toml",
                  "name": "TOML",
                  "extensions": ["toml", "lock"],
                  "caseInsensitive": false,
                  "lineComment": "#",
                  "keywords": ["true", "false", "table", "array", "key", "value", "datetime"]
                }
                """.trimIndent()
            )
            File(dir, "README.txt").writeText(
                """
                推荐直接在「插件」页新建，会写成统一的 plugin.json。
                也可以在这里放一个语法 JSON，字段：
                  id           唯一标识
                  name         显示名
                  extensions   扩展名数组，不带点
                  keywords     关键字数组
                  lineComment  行注释前缀，可省略
                  blockStart / blockEnd  块注释，可省略
                  caseInsensitive  关键字是否忽略大小写
                改完重新打开编辑器生效。
                """.trimIndent()
            )
        }
    }

    private fun parse(raw: String): SyntaxPlugin? = runCatching {
        val o = JSONObject(raw)
        val id = o.optString("id").ifBlank { return null }
        val exts = ArrayList<String>()
        (o.opt("extensions") as? JSONArray)?.let { arr ->
            for (i in 0 until arr.length()) exts.add(arr.optString(i))
        }
        val keywords = HashSet<String>()
        (o.opt("keywords") as? JSONArray)?.let { arr ->
            for (i in 0 until arr.length()) keywords.add(arr.optString(i))
        }
        SyntaxPlugin(
            id = id,
            name = o.optString("name", id),
            extensions = exts,
            keywords = keywords,
            lineComment = o.optString("lineComment").ifBlank { null },
            blockStart = o.optString("blockStart").ifBlank { null },
            blockEnd = o.optString("blockEnd").ifBlank { null },
            caseInsensitive = o.optBoolean("caseInsensitive", false)
        )
    }.getOrNull()
}
