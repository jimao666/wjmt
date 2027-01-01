package com.suibian.sunfile.data.remote

import android.util.Base64
import org.xmlpull.v1.XmlPullParser
import java.io.FilterOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * WebDAV：PROPFIND 列目录，GET/PUT 读写，MKCOL 建目录，MOVE 改名。
 *
 * `webdav://` 与 `webdavs://` 分别映射到 http / https；
 * 如果直接填 `http(s)://`，也按 WebDAV 处理。
 */
class WebDavFs(
    private val t: RemoteTarget,
    timeoutSec: Int,
    private val connectionFactory: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection }
) : RemoteFs {

    override val label: String = "WebDAV · ${t.displayHost}"
    override val capabilities = RemoteFs.Capabilities(append = false, atomicReplace = false, recursiveDelete = true, rename = true, movesAcrossDirectories = true)

    private val timeoutMs = timeoutSec.coerceIn(3, 120) * 1000
    private val secure = t.scheme == "https" || t.scheme == "webdavs"
    private val base: String
    private val authHeader: String?

    private val dateFmt = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US)

    init {
        val scheme = if (secure) "https" else "http"
        val portPart = if (t.port > 0 && !((secure && t.port == 443) || (!secure && t.port == 80))) ":${t.port}" else ""
        val p = t.path.trimEnd('/')
        require(!t.host.contains('/') && !t.host.contains('@') && !t.host.contains(0.toChar())) { "WebDAV主机名无效" }
        base = "$scheme://${t.host}$portPart$p"
        authHeader = if (t.user.isNotBlank()) {
            "Basic " + Base64.encodeToString("${t.user}:${t.password}".toByteArray(), Base64.NO_WRAP)
        } else null
        // 先探一次，把「地址写错」和「没有权限」区分开
        try {
            propfind("/", 0)
        } catch (e: RemoteException) {
            throw e
        } catch (e: Exception) {
            throw RemoteException("WebDAV 连接失败：${e.message}", e)
        }
    }

    private fun encodeSegment(value: String): String = java.net.URLEncoder.encode(value, "UTF-8")
        .replace("+", "%20").replace("%21", "!").replace("%27", "'").replace("%28", "(")
        .replace("%29", ")").replace("%7E", "~")

    private fun decodeSegment(value: String): String = java.net.URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")

    private fun urlFor(path: String): String {
        val p = normalizePath(path)
        if (p == "/") return "$base/"
        val enc = p.trim('/').split('/').joinToString("/") { encodeSegment(it) }
        return "$base/$enc"
    }

    private fun open(method: String, path: String): HttpURLConnection {
        val conn = connectionFactory(URL(urlFor(path)))
        try { conn.requestMethod = method }
        catch (failure: java.net.ProtocolException) {
            conn.disconnect()
            throw RemoteException("当前运行时不支持 WebDAV 方法 $method", failure)
        }
        conn.connectTimeout = timeoutMs
        conn.readTimeout = timeoutMs
        // Never forward Basic credentials through an untrusted cross-origin redirect.
        conn.instanceFollowRedirects = false
        authHeader?.let { conn.setRequestProperty("Authorization", it) }
        conn.setRequestProperty("User-Agent", "SunDocument/1.9")
        return conn
    }

    private fun propfind(path: String, depth: Int): List<RemoteEntry> {
        val conn = open("PROPFIND", path)
        conn.setRequestProperty("Depth", depth.toString())
        conn.setRequestProperty("Content-Type", "application/xml; charset=utf-8")
        val body = """<?xml version="1.0" encoding="utf-8"?>
            <d:propfind xmlns:d="DAV:"><d:prop>
            <d:displayname/><d:getcontentlength/><d:getlastmodified/><d:resourcetype/>
            </d:prop></d:propfind>""".trimIndent()
        conn.doOutput = true
        conn.outputStream.use { it.write(body.toByteArray()) }
        val code = conn.responseCode
        if (code !in 200..299) {
            val msg = runCatching { conn.errorStream?.bufferedReader()?.readText() }.getOrNull()
            conn.disconnect()
            throw RemoteException("WebDAV 返回 $code${if (msg.isNullOrBlank()) "" else "：${msg.take(120)}"}")
        }
        val result = ArrayList<RemoteEntry>()
        try {
            val factory = javax.xml.parsers.SAXParserFactory.newInstance().apply {
                isNamespaceAware = false
                runCatching { setFeature(javax.xml.XMLConstants.FEATURE_SECURE_PROCESSING, true) }
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            }
            val parser = factory.newSAXParser().xmlReader
            parser.setContentHandler(object : org.xml.sax.helpers.DefaultHandler() {
                private var textTag: String? = null
                private val text = StringBuilder()
                private var href: String? = null
                private var isDir = false
                private var size = 0L
                private var modified = 0L
                override fun startElement(uri: String?, localName: String?, qName: String?, attributes: org.xml.sax.Attributes?) {
                    val tag = qName?.substringAfter(':')?.lowercase() ?: return
                    if (tag == "response") { href = null; isDir = false; size = 0L; modified = 0L }
                    if (tag == "collection") isDir = true
                    if (tag in setOf("href", "getcontentlength", "getlastmodified")) { textTag = tag; text.setLength(0) }
                }
                override fun characters(ch: CharArray, start: Int, length: Int) { if (textTag != null) text.append(ch, start, length) }
                override fun endElement(uri: String?, localName: String?, qName: String?) {
                    val tag = qName?.substringAfter(':')?.lowercase() ?: return
                    when (tag) {
                        "href" -> href = text.toString().trim()
                        "getcontentlength" -> size = text.toString().trim().toLongOrNull() ?: 0L
                        "getlastmodified" -> modified = runCatching { parseDate(text.toString()) }.getOrDefault(0L)
                        "response" -> {
                            val h = href
                            if (!h.isNullOrBlank()) {
                                val rawPath = hrefToPath(h)
                                if (normalizePath(rawPath) != normalizePath(path)) {
                                    val name = decodeSegment(rawPath.trimEnd('/').substringAfterLast('/'))
                                    if (name.isNotBlank()) result.add(RemoteEntry(name, joinPath(normalizePath(path), name), isDir, if (isDir) 0 else size, modified))
                                }
                            }
                        }
                    }
                    if (tag == textTag) textTag = null
                }
            })
            parser.parse(org.xml.sax.InputSource(conn.inputStream))

        } finally {
            runCatching { conn.disconnect() }
        }
        result.sortWith(compareBy({ !it.isDir }, { it.name.lowercase() }))
        return result
    }

    private fun hrefToPath(href: String): String {
        val p = if (href.startsWith("http://") || href.startsWith("https://")) {
            runCatching { java.net.URI(href).rawPath }.getOrNull() ?: href
        } else href
        // 去掉 base 的路径前缀，只保留相对部分
        val basePath = runCatching { java.net.URI(base).rawPath }.getOrNull() ?: ""
        val rel = if (basePath.isNotBlank() && p.startsWith(basePath)) p.removePrefix(basePath) else p
        return if (rel.isBlank()) "/" else rel
    }

    private fun parseDate(s: String): Long =
        runCatching { dateFmt.parse(s.trim())?.time ?: 0L }.getOrDefault(0L)

    override fun list(path: String): List<RemoteEntry> = propfind(path, 1)

    override fun stat(path: String): RemoteEntry? {
        if (normalizePath(path) == "/") return RemoteEntry("/", "/", true)
        return runCatching { propfind(path, 0).firstOrNull() }.getOrNull()
    }

    override fun openInput(path: String): InputStream {
        val conn = open("GET", path)
        val code = conn.responseCode
        if (code !in 200..299) {
            conn.disconnect()
            throw RemoteException("下载失败：HTTP $code")
        }
        return conn.inputStream
    }

    override fun openOutput(path: String, append: Boolean): OutputStream {
        if (append) throw RemoteException("WebDAV服务端不提供安全追加语义；请先读取后由调用方显式重写")
        val conn = open("PUT", path)
        conn.doOutput = true
        conn.setChunkedStreamingMode(64 * 1024)
        conn.setRequestProperty("Content-Type", "application/octet-stream")
        val raw = conn.outputStream
        return object : FilterOutputStream(raw) {
            override fun close() {
                runCatching { flush() }
                runCatching { super.close() }
                val code = runCatching { conn.responseCode }.getOrDefault(-1)
                runCatching { conn.disconnect() }
                if (code !in 200..299) throw RemoteException("上传失败：HTTP $code")
            }
        }
    }

    override fun mkdir(path: String) {
        val p = normalizePath(path)
        if (p == "/") return
        var cur = ""
        for (seg in p.trim('/').split('/')) {
            cur += "/$seg"
            val conn = open("MKCOL", cur)
            conn.doOutput = true
            conn.outputStream.use { }
            val code = conn.responseCode
            conn.disconnect()
            // 405 = 已存在，忽略
            if (code !in 200..299 && code != 405) throw RemoteException("建立目录失败：HTTP $code")
        }
    }

    override fun delete(path: String, isDir: Boolean) {
        val p = normalizePath(path)
        if (p == "/") throw RemoteException("不能删除根目录")
        val conn = open("DELETE", p)
        val code = conn.responseCode
        conn.disconnect()
        if (code !in 200..299 && code != 404) throw RemoteException("删除失败：HTTP $code")
    }

    override fun rename(from: String, to: String) {
        val conn = open("MOVE", from)
        conn.setRequestProperty("Destination", urlFor(to))
        conn.setRequestProperty("Overwrite", "T")
        val code = conn.responseCode
        conn.disconnect()
        if (code !in 200..299) throw RemoteException("重命名失败：HTTP $code")
    }

    override fun close() = Unit
}
