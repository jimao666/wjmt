package com.suibian.sunfile.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.util.Base64
import android.util.LruCache
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors

/**
 * 自定义壁纸。
 *
 * 三种来源走同一条通道：本地图片（content://）、图片直链、图片 API。
 *
 * 图片 API 的返回并不总是「一张图」——大量壁纸站返回的是
 * `{"url": "https://…"}`、`{"data":{"imgurl":"…"}}`，或者一个 HTML 页面
 * （真正的图在 og:image / img src 里），甚至 `data:image/jpeg;base64,…`。
 * 这一版把这些都拆开：先按图片解码，失败就按 JSON / HTML / base64 找真正的图，
 * 再重新取一次。重定向也自己跟（http → https 的跨协议跳转系统默认不跟）。
 *
 * 缓存策略：磁盘与内存的键只看地址，不看 bust；bust 只用于「绕过缓存去拿新图」，
 * 并记进 State，避免「换一张」因为 key 没变而被提前 return 掉。
 */
object Backdrop {

    data class State(
        val bitmap: Bitmap? = null,
        val loading: Boolean = false,
        val error: String? = null,
        /** 当前显示内容对应的来源地址，用于避免重复加载同一张 */
        val key: String = "",
        /** 这张图是用哪个 bust 拉到的；bust 变化时必须重新拉 */
        val bust: Long = 0L
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    private val mem = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    private val pool = Executors.newSingleThreadExecutor { r ->
        Thread(r, "sun-backdrop").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
    }

    @Volatile
    private var token = 0

    private const val MAX_EDGE = 2048

    private fun dir(context: Context): File =
        File(context.cacheDir, "backdrop").apply { mkdirs() }

    private fun hash(text: String): String {
        val md = MessageDigest.getInstance("SHA-1")
        val bytes = md.digest(text.toByteArray())
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun cacheFile(context: Context, key: String) = File(dir(context), "$key.img")

    fun load(context: Context, source: String, bust: Long) {
        val src = source.trim()
        if (src.isEmpty()) {
            clear()
            return
        }
        val key = hash(src)
        val cur = _state.value
        // 同一地址、同一 bust、手里已经有图 —— 真的不用再拉
        if (cur.key == src && cur.bust == bust && (cur.bitmap != null || cur.loading)) return

        val my = ++token
        val cached = mem.get(key)
        if (cached != null) {
            // 先立刻显示旧图；bust 变了就后台再取新图
            _state.value = State(cached, bust > 0L && cur.bust != bust, null, src, bust)
            if (bust <= 0L) return
        } else {
            _state.value = State(cur.bitmap, true, null, src, bust)
        }

        val app = context.applicationContext
        pool.execute {
            var out: Bitmap? = null
            var err: String? = null
            try {
                val file = cacheFile(app, key)
                if (bust <= 0L && file.exists() && file.length() > 1024) {
                    out = decodeFile(file)
                    if (out == null) file.delete()
                }
                if (out == null) {
                    val bytes = fetchResolved(app, src, bust)
                    if (bytes != null) {
                        out = decodeBytes(bytes)
                        if (out != null) {
                            runCatching {
                                FileOutputStream(file).use { it.write(bytes) }
                                prune(app, key)
                            }
                        } else {
                            err = "这个地址返回的内容不是图片"
                        }
                    } else if (file.exists()) {
                        out = decodeFile(file)
                        if (out == null) err = "无法获取图片，检查链接或网络"
                    } else {
                        err = "无法获取图片，检查链接或网络"
                    }
                }
            } catch (e: OutOfMemoryError) {
                err = "图片过大，已放弃解码"
            } catch (e: Exception) {
                err = e.message?.let { "加载失败：$it" } ?: "加载失败"
            }
            if (my != token) return@execute
            if (out != null) {
                mem.put(key, out)
                _state.value = State(out, false, null, src, bust)
            } else {
                _state.value = State(_state.value.bitmap, false, err, _state.value.key, bust)
            }
        }
    }

    /** 强制重新拉一次当前地址（设置里的「换一张」） */
    fun refresh(context: Context, source: String) = load(context, source, System.currentTimeMillis())

    /** 设置页的「测试」：只下载并解码，不改变正在显示的壁纸 */
    fun probe(context: Context, source: String): String {
        val src = source.trim()
        if (src.isEmpty()) return "地址为空"
        return runCatching {
            val bytes = fetchResolved(context.applicationContext, src, System.currentTimeMillis())
                ?: return "连接失败：检查网络、域名与协议"
            val bmp = decodeBytes(bytes) ?: return "拿到了内容，但不是能解码的图片"
            "可用 · ${bmp.width}×${bmp.height} · ${bytes.size / 1024} KB"
        }.getOrElse { it.message ?: "未知错误" }
    }

    fun clear() {
        token++
        _state.value = State()
    }

    private fun withBust(src: String, bust: Long): String {
        if (bust <= 0L || !isRemote(src)) return src
        val sep = if (src.contains('?')) '&' else '?'
        return "$src${sep}_sun=$bust"
    }

    private fun prune(context: Context, keep: String) {
        val files = dir(context).listFiles()?.sortedByDescending { it.lastModified() } ?: return
        files.drop(6).forEach { f ->
            if (f.nameWithoutExtension != keep) f.delete()
        }
        val k = cacheFile(context, keep)
        if (k.exists()) k.setLastModified(System.currentTimeMillis())
    }

    private fun isRemote(src: String): Boolean =
        src.startsWith("http://", true) || src.startsWith("https://", true)

    // ---------------- 下载 ----------------

    /**
     * 取一张真正能解码的图片字节。
     * 直链直接下；JSON / HTML / base64 中转的，解析出图片地址后再下一跳（最多 3 跳）。
     */
    private fun fetchResolved(context: Context, src: String, bust: Long): ByteArray? {
        var current = withBust(src, bust)
        var referer = if (isRemote(src)) originOf(src) else null
        repeat(3) {
            val body = fetch(context, current, referer) ?: return null
            if (looksLikeImage(body)) return body
            // data:image/...;base64,xxx
            val text = runCatching { String(body, Charsets.UTF_8) }.getOrNull() ?: return null
            if (text.startsWith("data:image", true)) {
                val raw = decodeDataUri(text) ?: return null
                return raw
            }
            val next = extractImageUrl(text, current)
            if (next.isNullOrBlank()) return null
            referer = originOf(current)
            current = next
        }
        return null
    }

    private fun looksLikeImage(bytes: ByteArray): Boolean {
        if (bytes.size < 4) return false
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        val b2 = bytes[2].toInt() and 0xFF
        val b3 = bytes[3].toInt() and 0xFF
        return (b0 == 0xFF && b1 == 0xD8) ||                       // jpeg
            (b0 == 0x89 && b1 == 0x50 && b2 == 0x4E && b3 == 0x47) || // png
            (b0 == 0x47 && b1 == 0x49 && b2 == 0x46) ||            // gif
            (b0 == 0x42 && b1 == 0x4D) ||                          // bmp
            (b0 == 0x52 && b1 == 0x49 && b2 == 0x46 && b3 == 0x46) || // webp (RIFF)
            (b0 == 0x00 && b1 == 0x00 && b2 == 0x00)               // heif/avif 常见 ftyp 头
    }

    private fun decodeDataUri(text: String): ByteArray? = runCatching {
        val comma = text.indexOf(',')
        if (comma < 0) return null
        val meta = text.substring(0, comma)
        val payload = text.substring(comma + 1)
        if (meta.contains("base64", true)) Base64.decode(payload, Base64.DEFAULT) else null
    }.getOrNull()

    /** 从 JSON / HTML 里找真正的图片地址 */
    private fun extractImageUrl(text: String, base: String): String? {
        val trimmed = text.trim()
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            jsonImageUrl(trimmed)?.let { return absolute(it, base) }
        }
        val patterns = listOf(
            Regex("""<meta[^>]+property\s*=\s*["']og:image["'][^>]+content\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE),
            Regex("""<meta[^>]+content\s*=\s*["']([^"']+)["'][^>]+property\s*=\s*["']og:image["']""", RegexOption.IGNORE_CASE),
            Regex("""<img[^>]+src\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        )
        for (p in patterns) {
            p.find(text)?.groupValues?.getOrNull(1)?.let { if (it.isNotBlank()) return absolute(it, base) }
        }
        // 纯文本里只有一行图片地址的 API
        if (trimmed.length < 500 && Regex("""^https?://\S+\.(jpg|jpeg|png|webp|gif)(\?\S*)?$""", RegexOption.IGNORE_CASE)
                .matches(trimmed)
        ) return trimmed
        return null
    }

    private fun jsonImageUrl(text: String): String? {
        val keys = listOf(
            "url", "imgurl", "img_url", "image", "img", "pic", "picurl",
            "src", "hdurl", "original", "origin", "download", "imageUrl"
        )
        runCatching {
            val root: Any = if (text.startsWith("[")) JSONArray(text) else JSONObject(text)
            walkJson(root, keys, 0)?.let { return it }
        }
        // JSON 解析失败（尾部注释、非法转义）时退回正则
        for (k in keys) {
            val m = Regex("\"" + Regex.escape(k) + "\"\\s*:\\s*\"([^\"]+)\"", RegexOption.IGNORE_CASE)
                .find(text)?.groupValues?.getOrNull(1)
            if (!m.isNullOrBlank()) return unescapeJson(m)
        }
        return null
    }

    private fun walkJson(node: Any?, keys: List<String>, depth: Int): String? {
        if (node == null || depth > 4) return null
        when (node) {
            is JSONObject -> {
                for (k in keys) {
                    val v = node.optString(k)
                    if (v.startsWith("http") || v.startsWith("//")) return v
                }
                for (k in node.keys()) {
                    walkJson(node.opt(k), keys, depth + 1)?.let { return it }
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    walkJson(node.opt(i), keys, depth + 1)?.let { return it }
                }
            }
        }
        return null
    }

    private fun unescapeJson(s: String): String = s
        .replace("\\/", "/")
        .replace("\\u0026", "&")
        .replace("\\u003d", "=")
        .replace("\\u003f", "?")

    private fun absolute(url: String, base: String): String = when {
        url.startsWith("//") -> (if (base.startsWith("https")) "https:" else "http:") + url
        url.startsWith("http", true) -> url
        url.startsWith("/") -> originOf(base) + url
        else -> base.substringBeforeLast('/') + "/" + url
    }

    private fun originOf(url: String): String = runCatching {
        val u = URIish(url)
        "${u.scheme}://${u.host}${if (u.port > 0) ":${u.port}" else ""}"
    }.getOrDefault(url)

    private class URIish(val url: String) {
        private val u = runCatching { java.net.URI(url) }.getOrNull()
        val scheme: String get() = u?.scheme ?: "https"
        val host: String get() = u?.host ?: ""
        val port: Int get() = u?.port ?: -1
    }

    private fun fetch(context: Context, src: String, referer: String?): ByteArray? {
        if (!isRemote(src)) {
            val uri = Uri.parse(src)
            val stream: InputStream? = when {
                src.startsWith("file://") -> runCatching { File(uri.path!!).inputStream() }.getOrNull()
                else -> runCatching { context.contentResolver.openInputStream(uri) }.getOrNull()
            }
            return runCatching { stream?.use { it.readBytes() } }.getOrNull()
        }
        var current = src
        repeat(5) {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(encodeUrl(current)).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10_000
                    readTimeout = 25_000
                    instanceFollowRedirects = false
                    useCaches = false
                    setRequestProperty("Cache-Control", "no-cache, no-store")
                    setRequestProperty("Pragma", "no-cache")
                    setRequestProperty("Accept-Encoding", "identity")
                    setRequestProperty(
                        "User-Agent",
                        "Mozilla/5.0 (Linux; Android ${Build.VERSION.RELEASE}; Mobile) " +
                            "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36 SunDocument/2.4"
                    )
                    setRequestProperty(
                        "Accept",
                        "image/avif,image/webp,image/apng,image/*,application/json,text/html,*/*;q=0.8"
                    )
                    referer?.let { setRequestProperty("Referer", it) }
                }
                val code = conn.responseCode
                if (code in 300..399) {
                    val loc = conn.getHeaderField("Location") ?: return null
                    current = absolute(loc, current)
                    return@repeat
                }
                if (code !in 200..299) return null
                return conn.inputStream.use { readLimited(it) }
            } catch (e: Exception) {
                return null
            } finally {
                conn?.disconnect()
            }
        }
        return null
    }

    /** 壁纸不需要无限大：超过 40MB 直接放弃，避免把内存打爆 */
    private fun readLimited(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream(64 * 1024)
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > 40 * 1024 * 1024) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun encodeUrl(src: String): String = src.replace(" ", "%20")

    private fun sampleOf(w: Int, h: Int): Int {
        var sample = 1
        while (w / sample > MAX_EDGE || h / sample > MAX_EDGE) sample *= 2
        return sample
    }

    private fun decodeFile(file: File): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleOf(bounds.outWidth, bounds.outHeight)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        BitmapFactory.decodeFile(file.absolutePath, opts)
    }.getOrNull()

    private fun decodeBytes(bytes: ByteArray): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val viaDecoder = runCatching {
                val source = ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes))
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val sample = sampleOf(info.size.width, info.size.height)
                    if (sample > 1) decoder.setTargetSampleSize(sample)
                }
            }.getOrNull()
            if (viaDecoder != null) return viaDecoder
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleOf(bounds.outWidth, bounds.outHeight)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) }.getOrNull()
    }
}
