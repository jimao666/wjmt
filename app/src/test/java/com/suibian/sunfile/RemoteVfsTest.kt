package com.suibian.sunfile

import com.suibian.sunfile.data.NetKind
import com.suibian.sunfile.data.NetworkMount
import com.suibian.sunfile.data.remote.RemoteException
import com.suibian.sunfile.data.remote.RemoteTarget
import com.suibian.sunfile.data.remote.S3Fs
import com.suibian.sunfile.data.remote.WebDavFs
import org.junit.Assert.*
import org.junit.Test
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.util.concurrent.CopyOnWriteArrayList
import com.sun.net.httpserver.HttpServer

class RemoteVfsTest {
    private fun target(kind: NetKind, raw: String): RemoteTarget {
        val uri = java.net.URI(raw)
        val userInfo = uri.userInfo.orEmpty()
        val query = uri.rawQuery.orEmpty().split('&').filter { it.isNotEmpty() }.associate {
            java.net.URLDecoder.decode(it.substringBefore('='), "UTF-8") to java.net.URLDecoder.decode(it.substringAfter('=', ""), "UTF-8")
        }
        return RemoteTarget(kind, uri.scheme ?: kind.scheme, userInfo.substringBefore(':'), userInfo.substringAfter(':', ""),
            uri.host ?: error("host"), if (uri.port > 0) uri.port else 443, uri.path ?: "/", query)
    }

    @Test fun sharedPathNormalizationRejectsTraversal() {
        assertEquals("/folder/file name", com.suibian.sunfile.data.remote.normalizePath("folder//file name/"))
        assertTrue(runCatching { com.suibian.sunfile.data.remote.normalizePath("/a/../secret") }.isFailure)
        assertTrue(runCatching { com.suibian.sunfile.data.remote.normalizePath("/a/./b") }.isFailure)
        assertTrue(runCatching { com.suibian.sunfile.data.remote.normalizePath("/a\u0000b") }.isFailure)
    }

    @Test fun webDavPropfindDecodesHrefAndHonorsBasePathAndStatusErrors() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        try {
            val paths = CopyOnWriteArrayList<String>()
            server.createContext("/dav") { exchange ->
                paths += exchange.requestURI.rawPath
                if (exchange.requestURI.path == "/dav/fail") {
                    val body = "denied".toByteArray()
                    exchange.sendResponseHeaders(403, body.size.toLong()); exchange.responseBody.use { it.write(body) }
                } else {
                    exchange.requestBody.close()
                    val xml = """<?xml version="1.0"?><d:multistatus xmlns:d="DAV:">
                        <d:response><d:href>/dav/</d:href><d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat></d:response>
                        <d:response><d:href>/dav/a%20b.txt</d:href><d:propstat><d:prop><d:getcontentlength>3</d:getcontentlength><d:resourcetype/></d:prop></d:propstat></d:response>
                        </d:multistatus>""".toByteArray()
                    exchange.sendResponseHeaders(207, xml.size.toLong()); exchange.responseBody.use { it.write(xml) }
                }
            }
            server.start()
            val port = server.address.port
            val fs = WebDavFs(target(NetKind.WEBDAV, "http://127.0.0.1:$port/dav/"), 5) { url ->
                object : java.net.HttpURLConnection(url) {
                    private val delegate = url.openConnection() as java.net.HttpURLConnection
                    override fun connect() = delegate.connect()
                    override fun disconnect() = delegate.disconnect()
                    override fun usingProxy() = delegate.usingProxy()
                    override fun getInputStream() = delegate.inputStream
                    override fun getOutputStream() = delegate.outputStream
                    override fun getResponseCode() = delegate.responseCode
                    override fun getErrorStream() = delegate.errorStream
                    override fun setRequestMethod(method: String) { this.method = method; delegate.requestMethod = if (method == "PROPFIND") "GET" else method }
                    override fun setRequestProperty(key: String, value: String) = delegate.setRequestProperty(key, value)
                    override fun getHeaderField(name: String?) = delegate.getHeaderField(name)
                    override fun setDoOutput(value: Boolean) { delegate.doOutput = value }
                    override fun setConnectTimeout(timeout: Int) { delegate.connectTimeout = timeout }
                    override fun setReadTimeout(timeout: Int) { delegate.readTimeout = timeout }
                    override fun setInstanceFollowRedirects(follow: Boolean) { delegate.instanceFollowRedirects = follow }
                    override fun getInstanceFollowRedirects() = delegate.instanceFollowRedirects
                    override fun getRequestMethod() = method
                }
            }
            val list = fs.list("/")
            assertEquals(1, list.size)
            assertEquals("a b.txt", list.single().name)
            assertEquals("/a b.txt", list.single().path)
            assertTrue(paths.all { it.startsWith("/dav") })
            assertTrue(runCatching { fs.openInput("/fail") }.exceptionOrNull() is RemoteException)
            assertTrue(runCatching { fs.openInput("/../escape") }.isFailure)
        } finally { server.stop(0) }
    }

    @Test fun webDavRejectsXmlDoctypeAndExternalEntityResponses() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        try {
            server.createContext("/dav") { exchange ->
                exchange.requestBody.close()
                val xml = """<!DOCTYPE x [<!ENTITY e SYSTEM \"file:///etc/passwd\">]><d:multistatus xmlns:d=\"DAV:\"><d:response><d:href>&e;</d:href></d:response></d:multistatus>""".toByteArray()
                exchange.sendResponseHeaders(207, xml.size.toLong()); exchange.responseBody.use { it.write(xml) }
            }
            server.start()
            assertTrue(runCatching {
                WebDavFs(target(NetKind.WEBDAV, "http://127.0.0.1:${server.address.port}/dav/"), 5) { url ->
                    object : java.net.HttpURLConnection(url) {
                        private val delegate = url.openConnection() as java.net.HttpURLConnection
                        override fun connect() = delegate.connect()
                        override fun disconnect() = delegate.disconnect()
                        override fun usingProxy() = delegate.usingProxy()
                        override fun getInputStream() = delegate.inputStream
                        override fun getOutputStream() = delegate.outputStream
                        override fun getResponseCode() = delegate.responseCode
                        override fun getErrorStream() = delegate.errorStream
                        override fun setRequestMethod(method: String) { this.method = method; delegate.requestMethod = "GET" }
                        override fun setRequestProperty(key: String, value: String) = delegate.setRequestProperty(key, value)
                        override fun getHeaderField(name: String?) = delegate.getHeaderField(name)
                        override fun setDoOutput(value: Boolean) { delegate.doOutput = value }
                        override fun setConnectTimeout(timeout: Int) { delegate.connectTimeout = timeout }
                        override fun setReadTimeout(timeout: Int) { delegate.readTimeout = timeout }
                        override fun setInstanceFollowRedirects(follow: Boolean) { delegate.instanceFollowRedirects = follow }
                        override fun getInstanceFollowRedirects() = delegate.instanceFollowRedirects
                        override fun getRequestMethod() = method
                    }
                }
            }.isFailure)
        } finally { server.stop(0) }
    }

    @Test fun objectStoresExplicitlyRejectAppendRatherThanSilentlyTruncating() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        try {
            val requests = CopyOnWriteArrayList<String>()
            server.createContext("/") { exchange ->
                requests += exchange.requestMethod
                val bytes = byteArrayOf()
                exchange.sendResponseHeaders(200, 0); exchange.responseBody.use { it.write(bytes) }
            }
            server.start()
            val s3 = S3Fs(target(NetKind.OBJECT, "s3://access:secret@127.0.0.1:${server.address.port}/bucket/root?http=1"), 5)
            assertTrue(runCatching { s3.openOutput("/file", append = true) }.exceptionOrNull() is RemoteException)
            assertTrue(requests.isEmpty())
        } finally { server.stop(0) }
    }

    @Test fun s3ListRejectsTruncatedResponseWithoutFreshContinuationToken() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        try {
            server.createContext("/") { exchange ->
                val body = "<ListBucketResult><IsTruncated>true</IsTruncated></ListBucketResult>".toByteArray()
                exchange.sendResponseHeaders(200, body.size.toLong()); exchange.responseBody.use { it.write(body) }
            }
            server.start()
            val fs = S3Fs(target(NetKind.OBJECT, "s3://access:secret@127.0.0.1:${server.address.port}/bucket/root?http=1"), 5)
            assertTrue(runCatching { fs.list("/") }.isFailure)
        } finally { server.stop(0) }
    }

    @Test fun s3ListFollowsContinuationTokensAndEncodesKeys() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        try {
            val queries = CopyOnWriteArrayList<String>()
            server.createContext("/") { exchange ->
                val raw = exchange.requestURI.rawQuery.orEmpty()
                queries += raw
                val params = raw.split('&').associate { java.net.URLDecoder.decode(it.substringBefore('='), "UTF-8") to java.net.URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") }
                val xml = if (params["continuation-token"] == "page two") {
                    """<ListBucketResult><Contents><Key>root/c.txt</Key><Size>3</Size><LastModified>2024-01-01T00:00:00.000Z</LastModified></Contents><IsTruncated>false</IsTruncated></ListBucketResult>"""
                } else {
                    """<ListBucketResult><Contents><Key>root/a b.txt</Key><Size>2</Size><LastModified>2024-01-01T00:00:00.000Z</LastModified></Contents><CommonPrefixes><Prefix>root/folder/</Prefix></CommonPrefixes><IsTruncated>true</IsTruncated><NextContinuationToken>page two</NextContinuationToken></ListBucketResult>"""
                }
                val bytes = xml.toByteArray(StandardCharsets.UTF_8)
                exchange.sendResponseHeaders(200, bytes.size.toLong()); exchange.responseBody.use { it.write(bytes) }
            }
            server.start()
            val fs = S3Fs(target(NetKind.OBJECT, "s3://access:secret@127.0.0.1:${server.address.port}/bucket/root?http=1"), 5)
            val entries = fs.list("/")
            assertEquals(setOf("/a b.txt", "/folder", "/c.txt"), entries.map { it.path }.toSet())
            assertEquals(2, queries.size)
            assertTrue(queries[1].contains("continuation-token=page%20two"))
        } finally { server.stop(0) }
    }
}
