package com.suibian.sunfile.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.util.LruCache
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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
 * 三种来源走同一条通道：
 * - 本地图片（`content://`，系统相册选出来的）
 * - 图片直链（`https://…/a.jpg`）
 * - 图片 API（`https://…/random.php` 每次返回不同图，靠 [load] 的 bust 参数绕过网络与磁盘缓存）
 *
 * 不引入第三方图片库：壁纸只需要「一张大图」，按屏幕尺寸采样解码就够了。
 *
 * 缓存策略（上一版每次启动都换壁纸时最容易踩的地方）：
 * - 磁盘与内存的键只看**地址本身**，不看 bust。否则每次启动 bust 一变，
 *   缓存文件就永远命中不了，等于每次开机都重新下一张，网一差就只剩兜底渐变。
 * - bust 只作用在请求头上（`Cache-Control: no-cache` 与地址里追加的时间戳），
 *   用来让图床返回新图；拿到新图后覆盖同一份缓存。
 * - 新图没到之前旧图继续显示，失败也不清空已显示的图 —— 避免闪一下空白。
 */
object Backdrop {

    data class State(
        val bitmap: Bitmap? = null,
        val loading: Boolean = false,
        val error: String? = null,
        /** 当前显示内容对应的来源地址，用于避免重复加载同一张 */
        val key: String = ""
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    private val mem = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    private val pool = Executors.newSingleThreadExecutor { r ->
        Thread(r, "sun-backdrop").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
    }

    /** 同一时刻只允许一个加载任务，切图时旧任务的结果直接丢弃 */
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

    /**
     * 加载壁纸。[bust] 只影响「要不要重新请求」，不影响缓存键：
     * 传 0 表示按缓存用，传时间戳表示强制换一张。
     */
    fun load(context: Context, source: String, bust: Long) {
        val src = source.trim()
        if (src.isEmpty()) {
            clear()
            return
        }
        val key = hash(src)
        if (_state.value.key == src && (_state.value.bitmap != null || _state.value.loading)) return

        val my = ++token
        val cached = mem.get(key)
        if (cached != null) {
            // 内存里已有这张，先立刻显示；如果这次是「换一张」再后台去取新图
            _state.value = State(cached, bust > 0, null, src)
            if (bust <= 0L) return
        } else {
            _state.value = State(_state.value.bitmap, true, null, src)
        }

        val app = context.applicationContext
        val requestUrl = withBust(src, bust)
        pool.execute {
            var out: Bitmap? = null
            var err: String? = null
            try {
                val file = cacheFile(app, key)
                // 不是「换一张」时才吃磁盘缓存；换图要真正走一次网络
                if (bust <= 0L && file.exists() && file.length() > 1024) {
                    out = decodeFile(file)
                    if (out == null) file.delete()
                }
                if (out == null) {
                    val bytes = fetch(app, requestUrl)
                    if (bytes != null) {
                        out = decodeBytes(bytes)
                        if (out != null) {
                            runCatching {
                                FileOutputStream(file).use { it.write(bytes) }
                                prune(app, key)
                            }
                        } else {
                            err = "这个地址返回的不是图片"
                        }
                    } else if (file.exists()) {
                        // 网络失败但手里有旧图：先把旧图放出来，别让界面空着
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
                _state.value = State(out, false, null, src)
            } else {
                // 失败时保留原来显示的那张（如果有）
                _state.value = State(_state.value.bitmap, false, err, _state.value.key)
            }
        }
    }

    /** 强制重新拉一次当前地址（设置里的「换一张」） */
    fun refresh(context: Context, source: String) = load(context, source, System.currentTimeMillis())

    fun clear() {
        token++
        _state.value = State()
    }

    /**
     * 给图片 API 加时间戳，绕开图床与中间层的缓存。
     * 只对 http(s) 生效；本地 content:// 不能加参数，否则 Uri 直接失效。
     */
    private fun withBust(src: String, bust: Long): String {
        if (bust <= 0L || !isRemote(src)) return src
        val sep = if (src.contains('?')) '&' else '?'
        return "$src${sep}_sun=$bust"
    }

    /** 只保留最近 6 张，API 换图不会把缓存目录撑爆 */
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

    private fun fetch(context: Context, src: String): ByteArray? {
        if (!isRemote(src)) {
            val uri = Uri.parse(src)
            val stream: InputStream? = when {
                src.startsWith("file://") -> runCatching { File(uri.path!!).inputStream() }.getOrNull()
                else -> runCatching { context.contentResolver.openInputStream(uri) }.getOrNull()
            }
            return runCatching { stream?.use { it.readBytes() } }.getOrNull()
        }
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(src).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 25_000
                instanceFollowRedirects = true
                // 换图时不能吃任何中间缓存
                useCaches = false
                setRequestProperty("Cache-Control", "no-cache, no-store")
                setRequestProperty("Pragma", "no-cache")
                // 部分图床会拦没有 UA / Referer 的请求
                setRequestProperty(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android ${Build.VERSION.RELEASE}) SunDocument/2.3"
                )
                setRequestProperty(
                    "Accept",
                    "image/avif,image/webp,image/apng,image/*,*/*;q=0.8"
                )
            }
            if (conn.responseCode !in 200..299) return null
            conn.inputStream.use { it.readBytes() }
        } catch (e: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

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

    /**
     * 解码。API 28 起优先用 ImageDecoder —— 它对 HEIF / AVIF / 动图首帧
     * 的支持比 BitmapFactory 完整，不少图床现在直接回 webp/avif。
     */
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
