package com.suibian.sunfile.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/** 用户自行添加的本地存储：只存路径与显示名，不做挂载 */
data class LocalMount(
    val name: String,
    val path: String,
    /** 通过系统目录选择器拿到时附带的 SAF 授权 uri，用于跨进程访问 */
    val uri: String = ""
)

/** 支持的远程协议；对象存储按 S3 兼容接口处理 */
enum class NetKind(val label: String, val scheme: String) {
    FTP("FTP", "ftp"),
    FTPS("FTPS", "ftps"),
    SFTP("SFTP", "sftp"),
    SMB("SMB", "smb"),
    WEBDAV("WebDAV", "webdav"),
    OBJECT("对象存储", "s3");

    companion object {
        fun of(scheme: String): NetKind? =
            entries.firstOrNull { it.scheme == scheme.lowercase() }

        /** 从链接前缀猜协议，猜不到按 SMB 处理（最常见） */
        fun guess(uri: String): NetKind {
            val s = uri.substringBefore("://", "").lowercase()
            return of(s) ?: when (s) {
                "webdavs" -> WEBDAV
                "http", "https" -> WEBDAV
                else -> SMB
            }
        }
    }
}

/** 网络存储：名称 + 链接 + 协议 + 分组 */
data class NetworkMount(
    val name: String,
    val uri: String,
    val group: String = DEFAULT_GROUP,
    val kind: NetKind = NetKind.guess(uri),
    /** 备注：一句人类可读的说明，例如「公司文件服务器，只读」 */
    val note: String = "",
    /** 远端文件名编码。中文 FTP/WebDAV 常见 GBK，默认 UTF-8 */
    val charset: String = "UTF-8"
) {
    /** 去掉 fragment（charset 等元数据）后的真实地址 */
    val address: String get() = uri.substringBefore('#')

    /** smb:// / ftp:// / http:// / webdav:// 里的协议名 */
    val scheme: String get() = uri.substringBefore("://", "").lowercase()
}

const val DEFAULT_GROUP = "默认分组"

data class StorageConfig(
    val locals: List<LocalMount> = emptyList(),
    val networks: List<NetworkMount> = emptyList(),
    val groups: List<String> = listOf(DEFAULT_GROUP)
)

/**
 * 侧边栏「本地存储 / 网络存储 / 分组」的持久化。
 *
 * 单独一个单例而不是塞进 AppPrefs：这份数据由侧边栏直接读写，
 * 与主题、编辑器等偏好没有耦合，分开放也避免每次改动整份 prefs 落盘。
 */
object StorageBook {
    private const val SP = "sun_storages"
    private const val KEY = "config"

    private var sp: SharedPreferences? = null

    private val _config = MutableStateFlow(StorageConfig())
    val config: StateFlow<StorageConfig> = _config

    fun ensure(context: Context) {
        if (sp != null) return
        synchronized(this) {
            if (sp != null) return
            val p = context.applicationContext.getSharedPreferences(SP, Context.MODE_PRIVATE)
            sp = p
            _config.value = decode(p.getString(KEY, null))
        }
    }

    fun addLocal(name: String, path: String, uri: String = ""): Boolean {
        // 只有 SAF 授权、换不出真实路径的目录（Termux、网盘）path 会是空的，靠 uri 记住
        val clean = if (path.isBlank() && uri.isNotBlank()) "" else SafPath.normalize(path)
        if (clean.isBlank() && uri.isBlank()) return false
        val cur = _config.value
        if (cur.locals.any { it.path == clean && it.uri == uri }) return false
        val label = name.trim().ifBlank {
            clean.substringAfterLast('/').ifBlank { "外部目录" }
        }
        commit(cur.copy(locals = cur.locals + LocalMount(label, clean, uri)))
        return true
    }

    fun removeLocal(path: String) {
        val cur = _config.value
        commit(cur.copy(locals = cur.locals.filterNot { it.path == path }))
    }

    fun addNetwork(
        name: String,
        uri: String,
        group: String,
        kind: NetKind? = null,
        note: String = "",
        charset: String = "UTF-8"
    ): Boolean {
        val u = uri.trim()
        if (u.isBlank()) return false
        val cur = _config.value
        if (cur.networks.any { it.uri == u }) return false
        val label = name.trim().ifBlank { u.substringAfter("://").substringBefore('/') }
        val g = group.ifBlank { DEFAULT_GROUP }
        val k = kind ?: NetKind.guess(u)
        commit(
            cur.copy(
                networks = cur.networks + NetworkMount(label, u, g, k, note, charset),
                groups = (cur.groups + g).distinct()
            )
        )
        return true
    }

    fun removeNetwork(uri: String) {
        val cur = _config.value
        commit(cur.copy(networks = cur.networks.filterNot { it.uri == uri }))
    }

    fun addGroup(name: String): Boolean {
        val n = name.trim()
        if (n.isBlank()) return false
        val cur = _config.value
        if (cur.groups.contains(n)) return false
        commit(cur.copy(groups = cur.groups + n))
        return true
    }

    fun renameGroup(from: String, to: String): Boolean {
        val target = to.trim()
        val cur = _config.value
        if (target.isBlank() || from == DEFAULT_GROUP || cur.groups.contains(target)) return false
        if (!cur.groups.contains(from)) return false
        commit(
            cur.copy(
                groups = cur.groups.map { if (it == from) target else it },
                networks = cur.networks.map { if (it.group == from) it.copy(group = target) else it }
            )
        )
        return true
    }

    /** 删除分组：组内网络存储退回默认分组，不连带删数据 */
    fun removeGroup(name: String) {
        if (name == DEFAULT_GROUP) return
        val cur = _config.value
        commit(
            cur.copy(
                groups = cur.groups.filterNot { it == name }.ifEmpty { listOf(DEFAULT_GROUP) },
                networks = cur.networks.map { if (it.group == name) it.copy(group = DEFAULT_GROUP) else it }
            )
        )
    }

    fun moveToGroup(uri: String, group: String) {
        val cur = _config.value
        val g = group.ifBlank { DEFAULT_GROUP }
        commit(
            cur.copy(
                groups = (cur.groups + g).distinct(),
                networks = cur.networks.map { if (it.uri == uri) it.copy(group = g) else it }
            )
        )
    }

    /** 组名 -> 该组下的网络存储 */
    fun grouped(config: StorageConfig): List<Pair<String, List<NetworkMount>>> {
        if (config.networks.isEmpty()) return emptyList()
        val order = config.groups.ifEmpty { listOf(DEFAULT_GROUP) }
        val byGroup = config.networks.groupBy { it.group }
        val known = order.mapNotNull { g -> byGroup[g]?.let { g to it } }
        val extra = byGroup.filterKeys { !order.contains(it) }.map { it.key to it.value }
        return known + extra
    }

    private fun commit(next: StorageConfig) {
        _config.value = next
        sp?.edit()?.putString(KEY, encode(next))?.apply()
    }

    private fun encode(c: StorageConfig): String {
        val root = JSONObject()
        root.put("locals", JSONArray().apply {
            c.locals.forEach { put(JSONObject().put("n", it.name).put("p", it.path).put("r", it.uri)) }
        })
        root.put("networks", JSONArray().apply {
            c.networks.forEach {
                put(
                    JSONObject()
                        .put("n", it.name)
                        .put("u", it.uri)
                        .put("g", it.group)
                        .put("k", it.kind.name)
                        .put("not", it.note)
                        .put("cs", it.charset)
                )
            }
        })
        root.put("groups", JSONArray().apply { c.groups.forEach { put(it) } })
        return root.toString()
    }

    private fun decode(raw: String?): StorageConfig {
        if (raw.isNullOrBlank()) return StorageConfig()
        return runCatching {
            val root = JSONObject(raw)
            val locals = root.optJSONArray("locals")?.let { arr ->
                (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    val p = o.optString("p")
                    if (p.isBlank()) null else LocalMount(o.optString("n", p), p, o.optString("r", ""))
                }
            } ?: emptyList()
            val nets = root.optJSONArray("networks")?.let { arr ->
                (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    val u = o.optString("u")
                    if (u.isBlank()) null else NetworkMount(
                        o.optString("n", u),
                        u,
                        o.optString("g", DEFAULT_GROUP),
                        runCatching { NetKind.valueOf(o.optString("k", "")) }.getOrNull()
                            ?: NetKind.guess(u),
                        note = o.optString("not", ""),
                        charset = o.optString("cs", "UTF-8")
                    )
                }
            } ?: emptyList()
            val groups = root.optJSONArray("groups")?.let { arr ->
                (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
            } ?: emptyList()
            StorageConfig(
                locals = locals,
                networks = nets,
                groups = (listOf(DEFAULT_GROUP) + groups).distinct()
            )
        }.getOrDefault(StorageConfig())
    }
}
