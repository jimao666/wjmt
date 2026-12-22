package com.suibian.sunfile.data

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/**
 * 特别鸣谢的名录。
 *
 * 名称与头像不写死：运行时向 GitHub API 取，项目取仓库所有者头像，
 * 个人取用户头像。只有「贡献说明」是本地文案 —— 它需要说清
 * 这个项目在本应用里具体承担了什么，机器猜不出来。
 */
data class Credit(
    /** true 表示 GitHub 用户，false 表示仓库 */
    val user: Boolean,
    /** 用户名或 owner/repo */
    val id: String,
    /** 本地兜底名称，网络失败时显示 */
    val fallbackName: String,
    /** 本地贡献说明 */
    val blurb: String,
    /** 分类：核心 / 组件 / 基础 */
    val group: String
) {
    val htmlUrl: String
        get() = if (user) "https://github.com/$id" else "https://github.com/$id"

    val apiUrl: String
        get() = if (user) "https://api.github.com/users/$id" else "https://api.github.com/repos/$id"
}

/** 远程取回的头像 / 名称 */
data class CreditInfo(
    val name: String,
    val avatar: String,
    val description: String = ""
)

object Credits {

    /** 名录顺序即展示顺序：核心 → 组件 → 基础 */
    val ALL: List<Credit> = listOf(
            Credit(true, "jimao666/wangji", "WJ管理器", "本应用基于原作者SunDocument开源项目的基础上二改而来，优化界面布局、增加功能提升可用性、非常感谢原项目作者的开源精神。", "思想家"),
        Credit(false, "deepseek-ai", "deepseek", "deepseek 提供大语言模型能力，为本应用提供AI对话、代码分析与智能助手支持。", "操盘手"),

        Credit(false, "suibian-sun/SunDocument", "SunDocument", "本应用本身。文件管理双栏、文本与十六进制编辑器、对比分析器与全部底层实现都由这个项目完成。", "核心"),
        Credit(true, "suibian-sun", "suibian-sun", "SunDocument 的作者与维护者，负责产品设计与全部代码。", "核心"),

        Credit(false, "RikkaApps/Shizuku", "Shizuku", "为本应用提供免 Root 的 shell 通道，Android/data、obb 与根目录的读写依赖它。", "组件"),
        Credit(false, "iamr0s/Dhizuku", "Dhizuku", "提供设备所有者级别的安装与权限代理能力。", "组件"),
        Credit(false, "caverock/androidsvg", "AndroidSVG", "图片查看器里的 SVG 渲染由这个项目完成。", "组件"),
        Credit(false, "zhanghai/libarchive-android", "libarchive-android", "压缩包查看器的 RAR4 / RAR5 解包能力来自它（libarchive）。", "组件"),
        Credit(false, "lingala/zip4j", "zip4j", "压缩包密码（AES-256 / ZipCrypto）的读写实现。", "组件"),
        Credit(false, "apache/commons-compress", "commons-compress", "7z / xz / bzip2 压缩格式的读写实现。", "组件"),
        Credit(false, "tukaani-project/xz", "XZ for Java", "xz 压缩格式的底层编解码。", "组件"),
        Credit(false, "mwiede/jsch", "JSch", "远程管理里的 SFTP 连接依赖它。", "组件"),
        Credit(false, "hierynomus/smbj", "smbj", "SMB 2/3 网络存储的协议实现。", "组件"),
        Credit(false, "apache/commons-net", "commons-net", "FTP / FTPS 客户端实现。", "组件"),
        Credit(false, "JesusFreke/smali", "smali / baksmali", "Smali 反汇编与汇编，由 dexlib2 与 baksmali 提供。", "组件"),
        Credit(false, "PKief/material-icon-theme", "Material Icon Theme", "文件图标库，按扩展名与目录名匹配全部 SVG 图标。", "组件"),
        Credit(false, "LazyVim/LazyVim", "LazyVim", "编辑器的「多来源补全 + 优先级」与 Treesitter 式高亮，按它的组织方式实现。", "组件"),
        Credit(false, "termux/termux-app", "Termux", "内置终端的交互方式、提示符与目录上报（OSC 7）参考了它。", "组件"),
        Credit(false, "aosp-mirror/platform_system_core", "toybox", "终端依赖的 sh / ls / cp 等基础命令来自 Android 自带的 toybox。", "组件"),

        Credit(false, "androidx/androidx", "AndroidX", "Jetpack Compose 与 AndroidX 提供了整个界面框架与生命周期能力。", "基础"),
        Credit(false, "JetBrains/kotlin", "Kotlin", "开发语言、协程运行时与编译器。", "基础"),
        Credit(true, "RikkaW", "RikkaW", "Shizuku 的作者，免 Root 授权方案的设计者。", "基础"),
        Credit(false, "google/bundletool", "bundletool", "APK 的 v1/v2/v3 签名校验与重签名（apksig）能力。", "基础"),
        Credit(false, "Kotlin/kotlinx.coroutines", "kotlinx.coroutines", "全应用的异步与并发基础：文件遍历、网络、加解密都跑在它上面。", "基础"),
        Credit(false, "apache/commons-net", "commons-net", "FTP / FTPS 客户端；同时提供网络传输的编码与流处理工具。", "基础"),
        Credit(false, "qos-ch/slf4j", "SLF4J", "smbj 等库的日志门面，打包时用 no-op 实现避免多余输出。", "基础"),
        Credit(false, "FrodoKEM/FrodoKEM", "FrodoKEM", "后量子加密采用的 LWE 格密码方案与公开参数。", "基础")
    )

    private val memo = ConcurrentHashMap<String, CreditInfo>()

    /** 头像字节缓存：列表来回滚动时不重复下载，超过 48 张直接丢弃重来 */
    private val avatarMemo = ConcurrentHashMap<String, ByteArray>()

    private fun cacheFile(context: Context) = File(context.filesDir, "credits.json")

    /**
     * 取一个条目的名称与头像。
     * 先看内存缓存，再看磁盘缓存（7 天），最后才打网络；失败时用本地兜底名称。
     */
    fun info(context: Context, credit: Credit): CreditInfo {
        memo[credit.id]?.let { return it }
        val stored = readCache(context)
        stored[credit.id]?.let {
            memo[credit.id] = it
            return it
        }
        val fetched = fetch(credit)
        if (fetched != null) {
            memo[credit.id] = fetched
            writeCache(context, credit.id, fetched)
            return fetched
        }
        val fallback = CreditInfo(credit.fallbackName, "")
        memo[credit.id] = fallback
        return fallback
    }

    @Volatile
    private var diskLoaded = false
    private val diskCache = ConcurrentHashMap<String, CreditInfo>()

    private fun readCache(context: Context): Map<String, CreditInfo> {
        if (!diskLoaded) {
            diskCache.putAll(loadDisk(context))
            diskLoaded = true
        }
        return diskCache
    }

    private fun loadDisk(context: Context): Map<String, CreditInfo> = runCatching {
        val f = cacheFile(context)
        if (!f.isFile || System.currentTimeMillis() - f.lastModified() > 7L * 24 * 3600 * 1000) return emptyMap()
        val root = JSONObject(f.readText())
        val out = HashMap<String, CreditInfo>()
        root.keys().forEach { key ->
            val o = root.optJSONObject(key) ?: return@forEach
            val avatar = o.optString("avatar")
            if (avatar.isNotBlank()) {
                out[key] = CreditInfo(o.optString("name"), avatar, o.optString("desc"))
            }
        }
        out
    }.getOrDefault(emptyMap())

    @Synchronized
    private fun writeCache(context: Context, key: String, info: CreditInfo) {
        diskCache[key] = info
        runCatching {
            val f = cacheFile(context)
            val root = if (f.isFile) runCatching { JSONObject(f.readText()) }.getOrDefault(JSONObject()) else JSONObject()
            root.put(
                key,
                JSONObject()
                    .put("name", info.name)
                    .put("avatar", info.avatar)
                    .put("desc", info.description)
            )
            f.writeText(root.toString())
            if (root.length() >= 2) f.setLastModified(System.currentTimeMillis())
        }
    }

    private fun fetch(credit: Credit): CreditInfo? = runCatching {
        val conn = (URL(credit.apiUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 6000
            readTimeout = 8000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "SunDocument")
        }
        try {
            if (conn.responseCode !in 200..299) return null
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val o = JSONObject(body)
            if (credit.user) {
                CreditInfo(
                    name = o.optString("name").ifBlank { o.optString("login", credit.fallbackName) },
                    avatar = o.optString("avatar_url"),
                    description = o.optString("bio")
                )
            } else {
                val owner = o.optJSONObject("owner")
                CreditInfo(
                    name = o.optString("full_name").ifBlank { credit.fallbackName },
                    avatar = owner?.optString("avatar_url") ?: "",
                    description = o.optString("description")
                )
            }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    /** 下载头像字节；失败返回 null，由界面画本地占位图 */
    fun avatarBytes(url: String): ByteArray? {
        if (url.isBlank()) return null
        avatarMemo[url]?.let { return it }
        if (avatarMemo.size > 48) avatarMemo.clear()
        return downloadAvatar(url)?.also { if (it.size < 512 * 1024) avatarMemo[url] = it }
    }

    private fun downloadAvatar(url: String): ByteArray? = runCatching {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 6000
            readTimeout = 10000
            setRequestProperty("User-Agent", "SunDocument")
        }
        try {
            if (conn.responseCode !in 200..299) return null
            conn.inputStream.use { it.readBytes() }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()
}
