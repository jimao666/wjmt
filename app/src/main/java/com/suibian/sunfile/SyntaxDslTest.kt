package com.suibian.sunfile

import com.suibian.sunfile.ui.editor.MtsxDsl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * MT 语法 DSL 的离线回归：
 * - 只验证解析结果的结构，不依赖 Android UI；
 * - 覆盖内置资源目录下全部 .mtsx，防止打包时语法文件损坏；
 * - 覆盖 defines/include、颜色继承、关键字调用、非法输入与循环引用。
 */
class SyntaxDslTest {

    private fun syntaxRoot(): File {
        // Gradle 单元测试的工作目录是模块根目录（app/）。
        val candidates = listOf(
            File("src/main/assets/plugins/syntax"),
            File("app/src/main/assets/plugins/syntax")
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("找不到内置语法目录: ${candidates.map { it.absolutePath }}")
    }

    @Test
    fun `all bundled mtsx resources parse`() {
        // 若当前工作目录不同，按模块目录兜底查找，避免测试因相对路径失败。
        val files = syntaxRoot().listFiles()!!
            .filter { it.isFile && it.extension == "mtsx" }
            .sortedBy { it.name }
        assertTrue("内置语法文件为空", files.isNotEmpty())
        val failed = mutableListOf<String>()
        for (file in files) {
            val plugin = MtsxDsl.parse(file.readText())
            if (plugin == null) failed += file.name
        }
        assertEquals("以下文件解析失败: $failed", emptyList<String>(), failed)
    }

    @Test
    fun `language resources expose extensions`() {
        val names = syntaxRoot().listFiles()!!
            .filter { it.isFile && it.extension == "mtsx" }
            .map { it.name.removeSuffix(".mtsx") }
        for (name in names) {
            val file = File(syntaxRoot(), "$name.mtsx")
            val plugin = MtsxDsl.parse(file.readText())
            if (plugin == null) continue // 初始化资源（builtins/colors）另行处理
            if (plugin.patterns.isEmpty() && plugin.defines.isEmpty()) continue
            assertTrue("$name 没有绑定扩展名", plugin.extensions.isNotEmpty())
        }
    }

    @Test
    fun `defines include and keyword call are resolved`() {
        val plugin = MtsxDsl.parse(
            """
            {
                name: ["Demo", ".demo"]
                comment: {startsWith: "//", endsWith: "\n"}
                defines: [
                    "ident": /[a-z]+/
                ]
                contains: [
                    {match: include("ident") + /!/, 0: "keyword"}
                    {match: keywordsToRegex("alpha beta" "gamma"), 0: "keyword"}
                ]
            }
            """.trimIndent()
        )
        assertNotNull(plugin)
        assertEquals(listOf("demo"), plugin!!.extensions)
        assertEquals("[a-z]+!", plugin.patterns[0].match)
        val kw = Regex(plugin.patterns[1].match!!)
        assertTrue(kw.containsMatchIn("beta"))
        assertTrue(!kw.containsMatchIn("betagamma"))
    }

    @Test
    fun `color aliases resolve to the aliased value`() {
        val plugin = MtsxDsl.parse(
            """
            {
                name: ["Demo", ".demo"]
                colors: [
                    "base", #112233, #445566
                    "derived" > "base"
                ]
                contains: [{match: /x/}]
            }
            """.trimIndent()
        )
        assertNotNull(plugin)
        val base = plugin!!.colorMap["base"]
        assertNotNull("base 颜色未解析", base)
        assertEquals(base, plugin.colorMap["derived"])
    }

    @Test
    fun `invalid and cyclic input does not crash`() {
        assertNull(MtsxDsl.parse("{ name: [\"Bad\"] contains: [ {match: /unterminated } ]"))
        assertNull(MtsxDsl.parse("{ name: [\"Bad\"] contains: [ {match: shell(\"oops\")} ] }"))
        val cyclic = MtsxDsl.parse(
            """{ name: ["Loop", ".loop"] defines: ["a": include("a")] contains: [ {match: include("a")} ] }"""
        )
        // 自引用不展开成无限正则；至少保证不抛异常，匹配串为空或受限。
        assertTrue(cyclic == null || cyclic.patterns.all { (it.match?.length ?: 0) < 1_000_000 })
    }

    @Test
    fun `root pseudo language without extensions reports itself`() {
        val roots = MtsxDsl.parse("""{ name: #JAVA_QUOTED_STRING# contains: [{match: /\\./}] }""")
        // 纯 builtin 定义文件不应被误当成某个文件后缀的语法。
        assertTrue(roots == null || roots.extensions.isEmpty())
    }

    @Test
    fun `deep include chains stay bounded`() {
        val defines = (0 until 40).joinToString("\n") { i ->
            """"d$i": include("d${i + 1}")"""
        } + "\n" + """"d40": /ok/"""
        val plugin = MtsxDsl.parse(
            """{ name: ["Deep", ".deep"] defines: [$defines] contains: [ {match: include("d0")} ] }"""
        )
        assertNotNull(plugin)
        val match = plugin!!.patterns.firstOrNull()?.match
        // 40 层引用超过 32 层上限，应被截断而不是栈溢出或生成超长正则。
        if (match != null) assertTrue("引用展开未被限制: ${match.length}", match.length <= 100_000)
    }
}