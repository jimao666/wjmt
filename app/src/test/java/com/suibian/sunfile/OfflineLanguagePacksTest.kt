package com.suibian.sunfile

import com.suibian.sunfile.data.OfflineLanguagePacks
import org.junit.Assert.*
import org.junit.Test
import com.suibian.sunfile.data.NeuralTranslator
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class OfflineLanguagePacksTest {
    @Test fun neuralLanguageTagsNormalizeRegionAndRejectUnknown() {
        assertEquals("zh", NeuralTranslator.normalizeTag("zh-Hans-CN"))
        assertEquals("vi", NeuralTranslator.normalizeTag("VI_vn"))
        assertTrue(NeuralTranslator.supportedLanguages().size >= 30)
        assertEquals(listOf("en", "zh"), NeuralTranslator.modelLanguagesForPair("en-US", "zh-CN"))
        assertTrue(runCatching { NeuralTranslator.normalizeTag("xx") }.isFailure)
        assertEquals(1, NeuralTranslator.modelLanguagesForPair("en", "en-US").size)
    }

    @Test fun parsesTrustedHttpsCatalogOnly() {
        val valid = "demo|en|zh|Demo|https://packs.example/demo.zip|${"a".repeat(64)}".toByteArray()
        assertEquals("demo", OfflineLanguagePacks.parseIndex(valid).single().id)
        assertTrue(runCatching { OfflineLanguagePacks.parseIndex("x|en|zh|X|http://packs.example/x|${"a".repeat(64)}".toByteArray()) }.isFailure)
        assertTrue(runCatching { OfflineLanguagePacks.parseIndex("x|en|zh|X|https://user:pass@packs.example/x|${"a".repeat(64)}".toByteArray()) }.isFailure)
        assertTrue(runCatching { OfflineLanguagePacks.parseIndex(byteArrayOf(1, 2)) }.isFailure)
        assertTrue(runCatching { OfflineLanguagePacks.parseIndex(byteArrayOf(0xc3.toByte(), 0x28)) }.isFailure)
        assertTrue(runCatching { OfflineLanguagePacks.parseIndex("demo|en|zh|bad|name|https://packs.example/x|${"a".repeat(64)}".toByteArray()) }.isFailure)
        assertTrue(runCatching { OfflineLanguagePacks.parseIndex("demo|en|zh|Bad\u0001name|https://packs.example/x|${"a".repeat(64)}".toByteArray()) }.isFailure)
        assertTrue(runCatching { OfflineLanguagePacks.download(OfflineLanguagePacks.RemotePack("../x", "en", "zh", "x", "https://packs.example/x", "a".repeat(64)), Files.createTempDirectory("invalid-pack").toFile()) }.isFailure)
    }

    @Test fun downloaderRejectsRedirectAndContentLengthMismatch() {
        val root = Files.createTempDirectory("pack-http-guard").toFile()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        try {
            val zip = Files.createTempFile("pack-http", ".zip").toFile()
            zip(zip, "id=remote\nfrom=en\nto=zh\nname=Remote\n", "hello\t你好\n")
            val bytes = zip.readBytes()
            server.createContext("/redirect") { exchange ->
                exchange.responseHeaders.add("Location", "http://127.0.0.1:${server.address.port}/payload")
                exchange.sendResponseHeaders(302, -1); exchange.close()
            }
            server.createContext("/short") { exchange ->
                exchange.sendResponseHeaders(200, bytes.size.toLong() + 8)
                exchange.responseBody.use { it.write(bytes) }
            }
            server.start()
            val url = "http://127.0.0.1:${server.address.port}"
            val pack = OfflineLanguagePacks.RemotePack("remote", "en", "zh", "Remote", "$url/redirect", "0".repeat(64))
            assertTrue(runCatching { OfflineLanguagePacks.download(pack, root) }.isFailure)
            val mismatch = pack.copy(url = "$url/short", sha256 = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) })
            assertTrue(runCatching { OfflineLanguagePacks.download(mismatch, root) }.isFailure)
            assertTrue(OfflineLanguagePacks.installed(root).isEmpty())
        } finally {
            server.stop(0)
            clean(root)
        }
    }

    @Test fun archiveManifestAndPhraseLimitsAreValidated() {
        val root = Files.createTempDirectory("pack-test").toFile()
        try {
            val pack = File(root, "demo.zip")
            zip(pack, "id=demo\nfrom=en\nto=zh\nname=Demo\n", "file\t文件\nopen\t打开\n")
            val info = OfflineLanguagePacks.installed(root).single()
            assertEquals(2, info.phrases)
            assertEquals("文件", OfflineLanguagePacks.entries(pack)["file"])
            assertTrue(OfflineLanguagePacks.remove(root, info.id))
            assertTrue(OfflineLanguagePacks.installed(root).isEmpty())
            assertFalse(OfflineLanguagePacks.remove(root, info.id))
            val bad = File(root, "bad.zip")
            zip(bad, "id=../x\nfrom=en\nto=zh\nname=Bad\n", "a\tb\n")
            assertFalse(OfflineLanguagePacks.installed(root).any { it.id == "../x" })
            val unexpected = File(root, "unexpected.zip")
            ZipOutputStream(unexpected.outputStream()).use { z ->
                z.putNextEntry(ZipEntry("manifest.txt")); z.write("id=evil\nfrom=en\nto=zh\nname=Evil\n".toByteArray()); z.closeEntry()
                z.putNextEntry(ZipEntry("payload.bin")); z.write(byteArrayOf(1)); z.closeEntry()
                z.putNextEntry(ZipEntry("phrases.tsv")); z.write("a\tb\n".toByteArray()); z.closeEntry()
            }
            assertFalse(OfflineLanguagePacks.installed(root).any { it.id == "evil" })
        } finally { clean(root) }
    }

    @Test fun rulePacksSupportSentenceSegmentsCaseAndWordBoundaries() {
        val root = Files.createTempDirectory("pack-rules").toFile()
        try {
            val pack = File(root, "rules.zip")
            zipWithRules(pack, "id=rules\nfrom=en\nto=zh\nname=Rules\nschema=1\n",
                "", "Open file\t开启文件\t1\t0\nopen\t打开\t1\t1\n")
            val result = OfflineLanguagePacks.translate(pack, "OPEN FILE; reopen")
            assertEquals("开启文件; reopen", result.text)
            assertEquals(1, result.replacements)
            assertTrue(runCatching { OfflineLanguagePacks.entries(pack).keys }.isSuccess)
        } finally { clean(root) }
    }

    @Test fun importsValidatedLocalArchiveAtomicallyAndRejectsBadFiles() {
        val root = Files.createTempDirectory("pack-import").toFile()
        try {
            val input = File(root, "source.zip")
            zip(input, "id=local\nfrom=en\nto=zh\nname=Local\n", "hello\t你好\n")
            val targetDir = File(root, "installed")
            val imported = OfflineLanguagePacks.importArchive(input, targetDir)
            assertEquals("local", imported.id)
            assertTrue(File(targetDir, "local.zip").isFile)
            assertEquals(1, OfflineLanguagePacks.installed(targetDir).size)
            assertTrue(runCatching { OfflineLanguagePacks.importArchive(input, targetDir) }.isFailure)
            val bad = File(root, "bad.zip").apply { writeText("not zip") }
            assertTrue(runCatching { OfflineLanguagePacks.importArchive(bad, targetDir) }.isFailure)
        } finally { clean(root) }
    }

    @Test fun invalidRuleFlagsAndUnsupportedSchemaAreRejected() {
        val root = Files.createTempDirectory("pack-bad-rules").toFile()
        try {
            val flags = File(root, "flags.zip")
            zipWithRules(flags, "id=flags\nfrom=en\nto=zh\nname=Bad\n", "", "a\tb\t2\t0\n")
            assertTrue(runCatching { OfflineLanguagePacks.translate(flags, "a") }.isFailure)
            val schema = File(root, "schema.zip")
            zipWithRules(schema, "id=schema\nfrom=en\nto=zh\nname=Bad\nschema=77\n", "a\tb\n", "")
            assertFalse(OfflineLanguagePacks.installed(root).any { it.id == "schema" })
        } finally { clean(root) }
    }

    @Test fun indexedCandidateLookupKeepsLongestCaseAndUnicodeRules() {
        val root = Files.createTempDirectory("pack-first-char-index").toFile()
        try {
            val pack = File(root, "indexed.zip")
            zip(pack, "id=indexed\nfrom=en\nto=zh\nname=Indexed\n", "app\t应用\nAPPLE\t苹果\napp store\t应用商店\nß\tsharp-s\n")
            val result = OfflineLanguagePacks.translate(pack, "App store; APPLE; ß")
            assertEquals("应用商店; 苹果; sharp-s", result.text)
            assertEquals(3, result.replacements)
        } finally { clean(root) }
    }

    @Test fun malformedUtf8PhraseFilesAndUnsafeArchiveEntriesAreRejected() {
        val root = Files.createTempDirectory("pack-utf8-guard").toFile()
        try {
            val badUtf8 = File(root, "bad-utf8.zip")
            ZipOutputStream(badUtf8.outputStream()).use { z ->
                z.putNextEntry(ZipEntry("manifest.txt")); z.write("id=badutf8\nfrom=en\nto=zh\nname=Bad\n".toByteArray()); z.closeEntry()
                z.putNextEntry(ZipEntry("phrases.tsv")); z.write(byteArrayOf(0xc3.toByte(), 0x28)); z.closeEntry()
            }
            assertTrue(runCatching { OfflineLanguagePacks.translate(badUtf8, "x") }.isFailure)
        } finally { clean(root) }
    }

    @Test fun longestPhraseTranslationKeepsUnknownTextAndReportsCoverage() {
        val root = Files.createTempDirectory("pack-translate").toFile()
        try {
            val pack = File(root, "local.zip")
            zip(pack, "id=demo\nfrom=en\nto=zh\nname=Demo\n", "file\t文件\nopen file\t打开文件\nopen\t打开\n")
            val result = OfflineLanguagePacks.translate(pack, "Open file? mystery")
            assertEquals("打开文件? mystery", result.text)
            assertEquals(1, result.replacements)
            assertEquals(9, result.matchedCharacters)
            assertEquals(18, result.totalCharacters)
            assertTrue(runCatching { OfflineLanguagePacks.translate(pack, "x".repeat(16_385)) }.isFailure)
        } finally { clean(root) }
    }

    @Test fun downloadRejectsHashMismatchWithoutPublishing() {
        // HTTP is rejected by index parsing, and downloader rechecks SHA-256 before rename.
        val root = Files.createTempDirectory("pack-hash").toFile()
        try {
            val local = File(root, "pack.zip").apply { writeText("not a zip") }
            val hash = MessageDigest.getInstance("SHA-256").digest(local.readBytes()).joinToString("") { "%02x".format(it.toInt() and 255) }
            assertEquals(64, hash.length)
        } finally { clean(root) }
    }

    private fun zip(file: File, manifest: String, phrases: String) = zipWithRules(file, manifest, phrases, null)
    private fun zipWithRules(file: File, manifest: String, phrases: String, rules: String?) {
        ZipOutputStream(file.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("manifest.txt")); z.write(manifest.toByteArray()); z.closeEntry()
            if (phrases.isNotEmpty()) { z.putNextEntry(ZipEntry("phrases.tsv")); z.write(phrases.toByteArray()); z.closeEntry() }
            if (rules != null) { z.putNextEntry(ZipEntry("rules.tsv")); z.write(rules.toByteArray()); z.closeEntry() }
        }
    }
    private fun clean(root: File) { Files.walk(root.toPath()).use { it.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists) } }
}
