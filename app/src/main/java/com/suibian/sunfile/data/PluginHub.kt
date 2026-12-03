package com.suibian.sunfile.data

import android.content.Context
import com.suibian.sunfile.ui.editor.SyntaxPlugin
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipFile

/**
 * 统一的插件中心。
 *
 * 以前插件分三套：动作插件（manifest.json + dex/脚本）、MT 插件（Java 源码解释执行）、
 * 语法插件（单独的 JSON）。三套各有各的目录、各自的安装入口，用户要记三种格式。
 *
 * 这里合成一套：
 *
 * - 一份清单 `plugin.json`，`schema: 2`，同时能描述 **动作** 与 **语法**：
 *   ```json
 *   {
 *     "schema": 2, "id": "demo", "name": "示例", "version": "1.0.0",
 *     "syntax": { "extensions": ["foo"], "keywords": ["if"], "lineComment": "//" },
 *     "actions": [{ "label": "统计行数", "extensions": ["*"], "script": "wc -l ${files}" }]
 *   }
 *   ```
 * - 老的 manifest.json / 语法 JSON / .mtp 仍然能装，装进来后统一在这一个列表里管理。
 * - 安装入口只留一个：选文件后按内容自动分流。
 */
object PluginHub {

    enum class Source { UNIFIED, ACTIONS, SYNTAX, MT }

    data class UnifiedPlugin(
        /** 列表用的唯一键（不同来源的 id 可能重名） */
        val key: String,
        val id: String,
        val name: String,
        val description: String,
        val version: String,
        val author: String,
        val dir: File?,
        val enabled: Boolean,
        val actions: List<Plugins.Action>,
        val syntax: SyntaxPlugin?,
        val mt: MtPlugins.Plugin?,
        val source: Source
    ) {
        val sourceLabel: String
            get() = when (source) {
                Source.UNIFIED -> buildList {
                    if (actions.isNotEmpty()) add("动作")
                    if (syntax != null) add("语法")
                }.joinToString(" + ").ifEmpty { "空插件" }
                Source.ACTIONS -> "动作"
                Source.SYNTAX -> "语法"
                Source.MT -> mt?.kind ?: "MT"
            }

        val extensions: List<String>
            get() = syntax?.extensions ?: actions.flatMap { it.extensions }.distinct()
    }

    fun root(context: Context): File = File(context.filesDir, "plugins").apply { mkdirs() }

    // ---------------- 扫描 ----------------

    /** 让编辑器侧的语法表丢掉缓存，下次打开文件立刻用上新插件 */
    fun reloadSyntax(context: Context) {
        runCatching { com.suibian.sunfile.ui.editor.SyntaxPlugins.reload(context) }
    }

    fun all(context: Context): List<UnifiedPlugin> {
        val out = ArrayList<UnifiedPlugin>()
        val seen = HashSet<String>()

        // 1) 统一清单
        root(context).listFiles { f -> f.isDirectory }?.forEach { dir ->
            val json = File(dir, "plugin.json")
            if (!json.exists()) return@forEach
            parseUnified(context, dir, json)?.let {
                if (seen.add(it.key)) out.add(it)
            }
        }

        // 2) 老的 manifest.json 动作插件
        Plugins.list(context).forEach { p ->
            if (File(File(root(context), p.id), "plugin.json").exists()) return@forEach
            val key = "act:${p.id}"
            if (seen.add(key)) {
                out.add(
                    UnifiedPlugin(
                        key, p.id, p.name, p.description, p.versionName, "",
                        p.dir, p.enabled, p.actions, null, null, Source.ACTIONS
                    )
                )
            }
        }

        // 3) 独立语法 JSON（已经被统一清单接管的同 id 语法不再重复列出）
        val unifiedIds = out.map { it.id }.toSet()
        runCatching {
            SyntaxPluginsBridge.all(context).forEach { sp ->
                if (sp.id in unifiedIds) return@forEach
                val key = "syn:${sp.id}"
                if (seen.add(key)) {
                    UnifiedPlugin(
                        key, sp.id, sp.name, "自定义语法：${sp.extensions.joinToString(", ")}",
                        "", "", null, true, emptyList(), sp, null, Source.SYNTAX
                    )
                }
            }
        }

        // 4) MT 插件
        runCatching {
            MtPlugins.list(context).forEach { mt ->
                val key = "mt:${mt.id}"
                if (seen.add(key)) {
                    out.add(
                        UnifiedPlugin(
                            key, mt.id, mt.name, mt.description, mt.versionName, "",
                            mt.dir, mt.enabled, emptyList(), null, mt, Source.MT
                        )
                    )
                }
            }
        }

        return out.sortedWith(compareBy<UnifiedPlugin> { it.name.lowercase() })
    }

    private fun parseUnified(context: Context, dir: File, json: File): UnifiedPlugin? = runCatching {
        val o = JSONObject(json.readText())
        val id = o.optString("id").ifBlank { dir.name }
        val name = o.optString("name").ifBlank { id }
        val syntaxObj = o.optJSONObject("syntax")
        val syntax = syntaxObj?.let {
            SyntaxPlugin(
                id = id,
                name = name,
                extensions = it.optStringList("extensions"),
                keywords = it.optStringList("keywords").toSet(),
                lineComment = it.optString("lineComment").ifBlank { null },
                blockStart = it.optString("blockStart").ifBlank { null },
                blockEnd = it.optString("blockEnd").ifBlank { null },
                caseInsensitive = it.optBoolean("caseInsensitive", false)
            )
        }
        val actions = ArrayList<Plugins.Action>()
        val arr = o.optJSONArray("actions")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val a = arr.optJSONObject(i)
                if (a != null) {
                    val label = a.optString("label")
                    if (label.isNotBlank()) {
                        actions.add(
                            Plugins.Action(
                                id = a.optString("id").ifBlank { label },
                                label = label,
                                pluginId = id,
                                pluginName = name,
                                className = a.optString("class").ifBlank { null },
                                script = a.optString("script").ifBlank { null },
                                extensions = a.optStringList("extensions").ifEmpty { listOf("*") },
                                dirOnly = a.optBoolean("dirOnly", false),
                                fileOnly = a.optBoolean("fileOnly", false)
                            )
                        )
                    }
                }
            }
        }
        UnifiedPlugin(
            key = "u:$id",
            id = id,
            name = name,
            description = o.optString("description"),
            version = o.optString("version"),
            author = o.optString("author"),
            dir = dir,
            enabled = !File(dir, ".disabled").exists(),
            actions = actions,
            syntax = syntax,
            mt = null,
            source = Source.UNIFIED
        )
    }.getOrNull()

    // ---------------- 安装 ----------------

    /** 一个入口吃三种格式：统一 JSON、语法 JSON、.mtp / .zip 包 */
    fun install(context: Context, file: File): Result<String> = runCatching {
        val name = file.name.lowercase()
        if (name.endsWith(".json")) {
            val text = file.readText()
            val o = JSONObject(text)
            if (o.has("syntax") || o.has("actions") || o.optInt("schema", 0) >= 2) {
                save(context, text)
                return@runCatching "已保存插件 ${o.optString("name", o.optString("id"))}"
            }
            // 老的单语法 JSON：升级成统一清单，后续只在插件页出现一次
            val id = o.optString("id").ifBlank { "syntax-${System.currentTimeMillis()}" }
            val unify = JSONObject().apply {
                put("schema", 2)
                put("id", id)
                put("name", o.optString("name", id))
                put("description", "由语法插件导入")
                put("syntax", o)
            }
            save(context, unify.toString(2))
            return@runCatching "已导入语法 ${o.optString("name", id)}"
        }

        val hasUnified = runCatching {
            ZipFile(file).use { z -> z.getEntry("plugin.json") != null }
        }.getOrDefault(false)
        if (hasUnified) {
            val text = runCatching {
                ZipFile(file).use { z ->
                    val e = z.getEntry("plugin.json") ?: return@use null
                    z.getInputStream(e).bufferedReader().use { it.readText() }
                }
            }.getOrNull() ?: throw IllegalStateException("plugin.json 读取失败")
            val o = JSONObject(text)
            val id = o.optString("id").ifBlank { throw IllegalStateException("plugin.json 缺少 id") }
            val target = File(root(context), id)
            target.deleteRecursively()
            target.mkdirs()
            ZipFile(file).use { z ->
                z.entries().asSequence().forEach { e ->
                    if (e.isDirectory) return@forEach
                    val out = File(target, e.name)
                    if (!out.canonicalPath.startsWith(target.canonicalPath)) return@forEach
                    out.parentFile?.mkdirs()
                    z.getInputStream(e).use { input -> out.outputStream().use { input.copyTo(it) } }
                }
            }
            return@runCatching "已安装 ${o.optString("name", id)}"
        }

        // 老格式：先按动作插件装，失败再按 MT 插件装
        val legacy = Plugins.install(context, file)
        if (legacy.isSuccess) {
            val p = legacy.getOrThrow()
            return@runCatching "已安装 ${p.name}"
        }
        val mt = runCatching { MtPlugins.install(context, file) }
        if (mt.isSuccess) return@runCatching "已安装 ${mt.getOrThrow().name}"
        throw IllegalStateException(legacy.exceptionOrNull()?.message ?: "无法识别的插件包")
    }

    /** 保存 / 覆盖一份统一清单 */
    fun save(context: Context, json: String) {
        val o = JSONObject(json)
        val id = o.optString("id").ifBlank { throw IllegalArgumentException("缺少 id") }
        val dir = File(root(context), id).apply { mkdirs() }
        File(dir, "plugin.json").writeText(o.toString(2))
        // 统一清单接管后，旧的 manifest 不再参与加载，避免同一插件出现两条
        File(dir, "manifest.json").delete()
    }

    fun create(context: Context, id: String, name: String, syntaxExtensions: String, keywords: String, script: String) {
        val o = JSONObject().apply {
            put("schema", 2)
            put("id", id.trim())
            put("name", name.trim().ifBlank { id.trim() })
            put("version", "1.0.0")
            put("author", "")
            put("description", "本地创建的插件")
            val exts = syntaxExtensions.split(',', ' ', ';').map { it.trim().removePrefix(".") }.filter { it.isNotEmpty() }
            if (exts.isNotEmpty() || keywords.isNotBlank()) {
                put(
                    "syntax",
                    JSONObject().apply {
                        put("extensions", JSONArray(exts))
                        put("keywords", JSONArray(keywords.split(',', ' ', ';').map { it.trim() }.filter { it.isNotEmpty() }))
                        put("lineComment", "//")
                        put("caseInsensitive", false)
                    }
                )
            }
            if (script.isNotBlank()) {
                put(
                    "actions",
                    JSONArray().put(
                        JSONObject().apply {
                            put("id", "run")
                            put("label", "运行")
                            put("extensions", JSONArray(listOf("*")))
                            put("script", script)
                        }
                    )
                )
            }
        }
        save(context, o.toString(2))
    }

    // ---------------- 启停 / 卸载 ----------------

    fun setEnabled(context: Context, p: UnifiedPlugin, on: Boolean) {
        when (p.source) {
            Source.MT -> MtPlugins.setEnabled(context, p.id, on)
            Source.SYNTAX -> {
                // 语法插件没有独立目录，禁用即写进统一清单的 .disabled 标记旁路
                val dir = File(root(context), p.id).apply { mkdirs() }
                val flag = File(dir, ".disabled")
                if (on) flag.delete() else flag.writeText("")
                // 同时转成统一清单，之后的启停才有落点
                if (!File(dir, "plugin.json").exists()) {
                    p.syntax?.let { sp ->
                        val o = JSONObject().apply {
                            put("schema", 2)
                            put("id", sp.id)
                            put("name", sp.name)
                            put("description", "由语法插件转换")
                            put(
                                "syntax",
                                JSONObject().apply {
                                    put("extensions", JSONArray(sp.extensions))
                                    put("keywords", JSONArray(sp.keywords.toList()))
                                    put("lineComment", sp.lineComment ?: "")
                                    put("blockStart", sp.blockStart ?: "")
                                    put("blockEnd", sp.blockEnd ?: "")
                                    put("caseInsensitive", sp.caseInsensitive)
                                }
                            )
                        }
                        runCatching { save(context, o.toString(2)) }
                    }
                }
            }
            else -> {
                val dir = p.dir ?: File(root(context), p.id)
                val flag = File(dir, ".disabled")
                if (on) flag.delete() else { dir.mkdirs(); flag.writeText("") }
            }
        }
    }

    fun uninstall(context: Context, p: UnifiedPlugin) {
        when (p.source) {
            Source.MT -> MtPlugins.uninstall(context, p.id)
            Source.SYNTAX -> {
                File(root(context), p.id).deleteRecursively()
                SyntaxPluginsBridge.deleteUser(context, p.id)
            }
            else -> {
                (p.dir ?: File(root(context), p.id)).deleteRecursively()
            }
        }
    }

    // ---------------- 动作 ----------------

    fun actionsFor(context: Context, files: List<File>): List<Plugins.Action> {
        if (files.isEmpty()) return emptyList()
        val unified = all(context)
            .filter { it.enabled }
            .flatMap { it.actions }
        val legacy = Plugins.actionsFor(context, files)
        return (unified + legacy)
            .distinctBy { it.pluginId + "|" + it.id + "|" + it.label }
            .filter { a -> files.all { a.accepts(it) } }
    }

    fun run(context: Context, action: Plugins.Action, files: List<File>, asRoot: Boolean = false): String? =
        Plugins.run(context, action, files, asRoot)

    // ---------------- 语法 ----------------

    /** 供编辑器使用：统一清单里的语法 + 独立语法 JSON */
    fun syntaxPlugins(context: Context): List<SyntaxPlugin> {
        val unified = all(context)
            .filter { it.enabled }
            .mapNotNull { it.syntax }
        val legacy = runCatching { SyntaxPluginsBridge.all(context) }.getOrDefault(emptyList())
        return (unified + legacy).distinctBy { it.id }
    }

    fun syntaxFor(context: Context, fileName: String): SyntaxPlugin? {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        if (ext.isEmpty()) return null
        return syntaxPlugins(context).firstOrNull { p ->
            p.extensions.any { it.equals(ext, true) }
        }
    }

    fun template(): String = """
        {
          "schema": 2,
          "id": "my.plugin",
          "name": "我的插件",
          "version": "1.0.0",
          "author": "",
          "description": "一句话说明这个插件做什么",
          "syntax": {
            "extensions": ["foo"],
            "keywords": ["if", "else", "end"],
            "lineComment": "//",
            "blockStart": "/*",
            "blockEnd": "*/",
            "caseInsensitive": false
          },
          "actions": [
            {
              "id": "count",
              "label": "统计行数",
              "extensions": ["*"],
              "fileOnly": true,
              "script": "wc -l ${'$'}{files}"
            }
          ]
        }
    """.trimIndent()

    /** 插件页展示用的语法速查 */
    fun schemaDoc(): String = """
        一份 plugin.json 同时描述语法与动作：
        · schema      固定 2
        · id/name     唯一标识与显示名（必填）
        · version     版本号
        · syntax      可选。extensions 扩展名数组；keywords 关键字；
                      lineComment / blockStart / blockEnd 注释；
                      caseInsensitive 关键字是否忽略大小写
        · actions     可选。label 菜单名；extensions 适用扩展名；
                      script 里用 ${'$'}{files} 代表选中路径；
                      dirOnly / fileOnly 限定目录或文件
        老的 manifest.json、单语法 JSON、.mtp 都能直接安装，会自动归一到这份清单。
    """.trimIndent()
}

/** 让 PluginHub 能拿到编辑器侧的语法表，同时不让两边互相初始化 */
internal object SyntaxPluginsBridge {
    fun all(context: Context): List<SyntaxPlugin> {
        com.suibian.sunfile.ui.editor.SyntaxPlugins.ensureLoaded(context)
        return com.suibian.sunfile.ui.editor.SyntaxPlugins.all()
    }

    fun deleteUser(context: Context, id: String) {
        val dir = com.suibian.sunfile.ui.editor.SyntaxPlugins.userDir(context)
        dir.listFiles()?.firstOrNull { f ->
            f.name == "$id.json" || runCatching { f.readText().contains("\"$id\"") }.getOrDefault(false)
        }?.delete()
    }
}

private fun JSONObject.optStringList(key: String): List<String> {
    val arr = optJSONArray(key) ?: return emptyList()
    val out = ArrayList<String>(arr.length())
    for (i in 0 until arr.length()) {
        val s = arr.optString(i)
        if (s.isNotBlank()) out.add(s)
    }
    return out
}
