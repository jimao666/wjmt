package com.suibian.sunfile

import com.suibian.sunfile.data.NetKind
import com.suibian.sunfile.data.remote.RemoteException
import com.suibian.sunfile.data.remote.RemoteTarget
import com.suibian.sunfile.data.remote.S3Fs
import com.suibian.sunfile.data.remote.WebDavFs
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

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

    private fun webDav(server: MockWebServer): WebDavFs = WebDavFs(
        target(NetKind.WEBDAV, server.url("/dav/").toString()), 5
    ) { url ->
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

    @Test fun sharedPathNormalizationRejectsTraversal() {
        assertEquals("/folder/file name", com.suibian.sunfile.data.remote.normalizePath("folder//file name/"))
        assertTrue(runCatching { com.suibian.sunfile.data.remote.normalizePath("/a/../secret") }.isFailure)
        assertTrue(runCatching { com.suibian.sunfile.data.remote.normalizePath("/a/./b") }.isFailure)
        assertTrue(runCatching { com.suibian.sunfile.data.remote.normalizePath("/a\u0000b") }.isFailure)
    }

    @Test fun webDavPropfindDecodesHrefAndHonorsBasePathAndStatusErrors() {
        val server = MockWebServer()
        try {
            val listing = MockResponse().setResponseCode(207).setBody("""<?xml version="1.0"?><d:multistatus xmlns:d="DAV:">
                <d:response><d:href>/dav/</d:href><d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat></d:response>
                <d:response><d:href>/dav/a%20b.txt</d:href><d:propstat><d:prop><d:getcontentlength>3</d:getcontentlength><d:resourcetype/></d:prop></d:propstat></d:response>
                </d:multistatus>""")
            server.enqueue(listing)
            server.enqueue(listing)
            server.enqueue(MockResponse().setResponseCode(403).setBody("denied"))
            server.start()
            val fs = webDav(server)
            val list = fs.list("/")
            assertEquals(1, list.size)
            assertEquals("a b.txt", list.single().name)
            assertEquals("/a b.txt", list.single().path)
            assertTrue(runCatching { fs.openInput("/fail") }.exceptionOrNull() is RemoteException)
            assertTrue(runCatching { fs.openInput("/../escape") }.isFailure)
            assertTrue(server.takeRequest().path!!.startsWith("/dav"))
        } finally { server.shutdown() }
    }

    @Test fun webDavRejectsXmlDoctypeAndExternalEntityResponses() {
        val server = MockWebServer()
        try {
            server.enqueue(MockResponse().setResponseCode(207).setBody("""<!DOCTYPE x [<!ENTITY e SYSTEM "file:///etc/passwd">]><d:multistatus xmlns:d="DAV:"><d:response><d:href>&e;</d:href></d:response></d:multistatus>"""))
            server.start()
            assertTrue(runCatching { webDav(server).list("/") }.isFailure)
        } finally { server.shutdown() }
    }

    @Test fun objectStoresExplicitlyRejectAppendRatherThanSilentlyTruncating() {
        val server = MockWebServer()
        try {
            server.start()
            val s3 = S3Fs(target(NetKind.OBJECT, "s3://access:secret@127.0.0.1:${server.port}/bucket/root?http=1"), 5)
            assertTrue(runCatching { s3.openOutput("/file", append = true) }.exceptionOrNull() is RemoteException)
            assertEquals(0, server.requestCount)
        } finally { server.shutdown() }
    }

    @Test fun s3ListRejectsTruncatedResponseWithoutFreshContinuationToken() {
        val server = MockWebServer()
        try {
            server.enqueue(MockResponse().setResponseCode(200).setBody("<ListBucketResult><IsTruncated>true</IsTruncated></ListBucketResult>"))
            server.start()
            val fs = S3Fs(target(NetKind.OBJECT, "s3://access:secret@127.0.0.1:${server.port}/bucket/root?http=1"), 5)
            assertTrue(runCatching { fs.list("/") }.isFailure)
        } finally { server.shutdown() }
    }

    @Test fun s3ListFollowsContinuationTokensAndEncodesKeys() {
        val server = MockWebServer()
        try {
            server.enqueue(MockResponse().setResponseCode(200).setBody("""<ListBucketResult><Contents><Key>root/a b.txt</Key><Size>2</Size><LastModified>2024-01-01T00:00:00.000Z</LastModified></Contents><CommonPrefixes><Prefix>root/folder/</Prefix></CommonPrefixes><IsTruncated>true</IsTruncated><NextContinuationToken>page two</NextContinuationToken></ListBucketResult>"""))
            server.enqueue(MockResponse().setResponseCode(200).setBody("""<ListBucketResult><Contents><Key>root/c.txt</Key><Size>3</Size><LastModified>2024-01-01T00:00:00.000Z</LastModified></Contents><IsTruncated>false</IsTruncated></ListBucketResult>"""))
            server.start()
            val fs = S3Fs(target(NetKind.OBJECT, "s3://access:secret@127.0.0.1:${server.port}/bucket/root?http=1"), 5)
            val entries = fs.list("/")
            assertEquals(setOf("/a b.txt", "/folder", "/c.txt"), entries.map { it.path }.toSet())
            assertEquals(2, server.requestCount)
            server.takeRequest(); val second = server.takeRequest()
            assertTrue(second.path!!.contains("continuation-token=page%20two"))
        } finally { server.shutdown() }
    }
}
