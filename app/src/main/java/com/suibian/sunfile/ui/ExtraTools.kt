package com.suibian.sunfile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import android.content.Intent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.suibian.sunfile.data.Archives
import com.suibian.sunfile.data.Axml
import com.suibian.sunfile.data.Shell
import com.suibian.sunfile.ui.components.sunDialogFrame
import com.suibian.sunfile.ui.theme.SunColors
import com.suibian.sunfile.ui.theme.SunShapes
import com.suibian.sunfile.util.Fmt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.File
import java.io.FileInputStream
import java.util.zip.ZipFile
import kotlin.math.min

/* =====================================================================================
 * 打开方式里那些「专属工具」的实现。
 *
 * 每个都只做一件事，但都要真的能看、能用：Xml 走二进制解码或格式化，
 * 字体给出真实样张，Class 解析常量池与方法表，Apks 列出分卷，
 * 脚本用本地 sh 真跑一遍，插件信息读包内清单，对比先挑第二个文件。
 * ===================================================================================== */

// ---------------------------------------------------------------- XML

@Composable
fun XmlScreen(
    file: File,
    onClose: () -> Unit,
    onEditText: (File) -> Unit,
    onEditBinary: (File) -> Unit
) {
    val state by produceState(initialValue = XmlState(), file) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val bytes = file.readBytes()
                // 二进制 AXML：文件头 0x0003 0x0008
                val binary = bytes.size > 8 &&
                    bytes[0] == 0x03.toByte() && bytes[1] == 0x00.toByte() &&
                    bytes[2] == 0x08.toByte() && bytes[3] == 0x00.toByte()
                if (binary) {
                    XmlState(text = Axml.decode(bytes), binary = true, ok = true)
                } else {
                    val raw = bytes.toString(Charsets.UTF_8)
                    XmlState(text = formatXml(raw), binary = false, ok = true)
                }
            }.getOrElse { XmlState(error = it.message ?: "读取失败") }
        }
    }

    val context = LocalContext.current
    OverlayShell(
        title = file.name,
        subtitle = if (state.binary) "二进制 XML（AXML）" else "XML 文本",
        onClose = onClose,
        actions = {
            IconButton(onClick = { copyText(context, state.text) }, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Outlined.ContentCopy, "复制", tint = SunColors.OnTopBar, modifier = Modifier.size(18.dp))
            }
            Text(
                "编辑",
                color = SunColors.Accent,
                fontSize = 12.sp,
                modifier = Modifier
                    .clip(SunShapes.Small)
                    .clickable { if (state.binary) onEditBinary(file) else onEditText(file) }
                    .padding(horizontal = 9.dp, vertical = 6.dp)
            )
        }
    ) {
        when {
            state.error != null -> EmptyState(state.error!!)
            state.text.isBlank() -> EmptyState("没有可显示的内容")
            else -> {
                LazyColumn(
                    Modifier.fillMaxSize().padding(horizontal = 12.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 10.dp)
                ) {
                val lines = state.text.lines()
                items(lines.size) { i ->
                    Text(
                        lines[i],
                        color = xmlLineColor(lines[i], SunColors),
                        fontSize = 11.sp,
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                        lineHeight = 16.sp,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                }
            }
        }
    }
}

private data class XmlState(
    val text: String = "",
    val binary: Boolean = false,
    val ok: Boolean = false,
    val error: String? = null
)

/** 极轻的缩进格式化：只按标签深度换行，不碰内容，保证原文不被改写 */
private fun formatXml(raw: String): String {
    if (raw.isBlank()) return raw
    // 已经是多行、带缩进的，原样返回，避免把用户排版打乱
    val lines = raw.lines()
    if (lines.count { it.isNotBlank() } > 2 && lines.any { it.startsWith("  ") || it.startsWith("\t") }) {
        return raw
    }
    val sb = StringBuilder()
    var depth = 0
    var i = 0
    val text = raw.trim()
    while (i < text.length) {
        val lt = text.indexOf('<', i)
        if (lt < 0) {
            sb.append(text.substring(i).trim())
            break
        }
        val head = text.substring(i, lt).trim()
        if (head.isNotEmpty()) {
            sb.append("  ".repeat(depth)).append(head).append('\n')
        }
        val gt = text.indexOf('>', lt)
        if (gt < 0) {
            sb.append(text.substring(lt))
            break
        }
        val tag = text.substring(lt, gt + 1)
        val closing = tag.startsWith("</")
        val selfClose = tag.endsWith("/>") || tag.startsWith("<?") || tag.startsWith("<!")
        if (closing) depth = (depth - 1).coerceAtLeast(0)
        sb.append("  ".repeat(depth)).append(tag).append('\n')
        if (!closing && !selfClose) depth++
        i = gt + 1
    }
    return sb.toString().trimEnd()
}

private fun xmlLineColor(line: String, c: com.suibian.sunfile.ui.theme.SunPalette): Color = when {
    line.trimStart().startsWith("<!--") -> c.CodeComment
    line.trimStart().startsWith("</") -> c.CodeTag
    line.trimStart().startsWith("<") -> c.CodeKeyword
    else -> c.TextPrimary
}

// ---------------------------------------------------------------- 字体

@Composable
fun FontScreen(file: File, onClose: () -> Unit) {
    val context = LocalContext.current
    val info by produceState(initialValue = FontInfo(), file) {
        value = withContext(Dispatchers.IO) { readFontInfo(file) }
    }
    val family = remember(file) {
        runCatching { FontFamily(Font(file)) }.getOrNull()
    }

    OverlayShell(
        title = file.name,
        subtitle = info.summary(),
        onClose = onClose
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            CardBlock("字体信息") {
                InfoLine("名称", info.fullName)
                InfoLine("家族", info.family)
                InfoLine("子家族", info.subFamily)
                InfoLine("版本", info.version)
                InfoLine("字形数", if (info.glyphs > 0) info.glyphs.toString() else "未知")
                InfoLine("大小", Fmt.size(file.length()))
                InfoLine("路径", file.absolutePath, mono = true)
            }
            Spacer(Modifier.height(10.dp))
            CardBlock("样张") {
                Text(
                    "永字八法 Aa Bb 0123",
                    color = SunColors.TextPrimary,
                    fontSize = 22.sp,
                    fontFamily = family ?: FontFamily.Default
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "春眠不觉晓，处处闻啼鸟。夜来风雨声，花落知多少。",
                    color = SunColors.TextSecondary,
                    fontSize = 14.sp,
                    lineHeight = 22.sp,
                    fontFamily = family ?: FontFamily.Default
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "The quick brown fox jumps over the lazy dog.\n0123456789 !@#$%^&*()",
                    color = SunColors.TextTertiary,
                    fontSize = 12.sp,
                    lineHeight = 19.sp,
                    fontFamily = family ?: FontFamily.Default
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    "设为应用字体",
                    color = SunColors.Accent,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(SunShapes.Small)
                        .clickable {
                            val store = com.suibian.sunfile.data.PrefsStore.get(context)
                            store.update {
                                it.copy(
                                    fontMode = "CUSTOM",
                                    fontPath = file.absolutePath,
                                    fontName = info.family.ifBlank { file.nameWithoutExtension },
                                    fontAsked = true
                                )
                            }
                            android.widget.Toast.makeText(
                                context, "已切换为该字体", android.widget.Toast.LENGTH_SHORT
                            ).show()
                        }
                        .padding(horizontal = 10.dp, vertical = 7.dp)
                )
            }
        }
    }
}

private data class FontInfo(
    val family: String = "",
    val subFamily: String = "",
    val fullName: String = "",
    val version: String = "",
    val glyphs: Int = 0
) {
    fun summary(): String = listOf(family, subFamily).filter { it.isNotBlank() }.joinToString(" · ")
}

/** 读 TTF/OTF 的 name 表与 maxp.numGlyphs；解析失败就只给文件大小 */
private fun readFontInfo(file: File): FontInfo {
    return runCatching {
        DataInputStream(file.inputStream().buffered()).use { din ->
            val tag = ByteArray(4).also { din.readFully(it) }
            val magic = String(tag, Charsets.ISO_8859_1)
            if (magic != "true" && magic != "OTTO" && magic != "ttcf") return@use FontInfo()
            din.skipBytes(4)
            val numTables = din.readUnsignedShort()
            var nameOff = -1
            var maxpOff = -1
            repeat(numTables) {
                val t = ByteArray(4).also { din.readFully(it) }
                din.skipBytes(4)
                val off = din.readInt()
                val len = din.readInt()
                val name = String(t, Charsets.ISO_8859_1)
                if (name == "name") nameOff = off
                if (name == "maxp") maxpOff = off
                if (len < 0) Unit
            }
            var family = ""
            var sub = ""
            var full = ""
            var version = ""
            if (nameOff > 0) {
                val raf = java.io.RandomAccessFile(file, "r")
                raf.seek(nameOff.toLong())
                val format = raf.readUnsignedShort()
                val count = raf.readUnsignedShort()
                val strOff = raf.readUnsignedShort()
                val want = mapOf(1 to "family", 2 to "sub", 4 to "full", 6 to "post")
                repeat(count) {
                    val platform = raf.readUnsignedShort()
                    val encoding = raf.readUnsignedShort()
                    raf.readUnsignedShort() // language
                    val nameId = raf.readUnsignedShort()
                    val len = raf.readUnsignedShort()
                    val off = raf.readUnsignedShort()
                    val key = want[nameId] ?: return@repeat
                    if (platform != 3 && platform != 0) return@repeat
                    val pos = raf.filePointer
                    raf.seek((nameOff + strOff + off).toLong())
                    val bytes = ByteArray(len).also { raf.readFully(it) }
                    raf.seek(pos)
                    val text = if (platform == 3 || encoding == 1) {
                        String(bytes, Charsets.UTF_16BE)
                    } else {
                        String(bytes, Charsets.ISO_8859_1)
                    }.trim('\u0000', ' ')
                    when (key) {
                        "family" -> if (family.isBlank()) family = text
                        "sub" -> if (sub.isBlank()) sub = text
                        "full" -> if (full.isBlank()) full = text
                        "post" -> if (version.isBlank()) version = text
                    }
                }
                raf.close()
            }
            var glyphs = 0
            if (maxpOff > 0) {
                val raf = java.io.RandomAccessFile(file, "r")
                raf.seek((maxpOff + 4).toLong())
                glyphs = raf.readUnsignedShort()
                raf.close()
            }
            FontInfo(
                family = family,
                subFamily = sub,
                fullName = full.ifBlank { family },
                version = version,
                glyphs = glyphs
            )
        }
    }.getOrElse { FontInfo() }
}

// ---------------------------------------------------------------- Class

@Composable
fun ClassScreen(file: File, onClose: () -> Unit) {
    val context = LocalContext.current
    val state by produceState(initialValue = ClassState(), file) {
        value = withContext(Dispatchers.IO) { parseClass(file) }
    }

    OverlayShell(
        title = file.name,
        subtitle = state.summary(),
        onClose = onClose,
        actions = {
            IconButton(
                onClick = { copyText(context, if (state.ok) state.dump else state.error ?: "") },
                modifier = Modifier.size(40.dp)
            ) {
                Icon(Icons.Outlined.ContentCopy, "复制", tint = SunColors.OnTopBar, modifier = Modifier.size(18.dp))
            }
        }
    ) {
        if (!state.ok) {
            EmptyState(state.error ?: "不是有效的 class 文件")
        } else {
            LazyColumn(
                Modifier.fillMaxSize().padding(horizontal = 12.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 10.dp)
            ) {
                items(state.dump.lines().size) { i ->
                    val line = state.dump.lines()[i]
                    Text(
                        line,
                        color = classLineColor(line, SunColors),
                        fontSize = 10.5.sp,
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                        lineHeight = 15.sp
                    )
                }
            }
        }
    }
}

private data class ClassState(
    val ok: Boolean = false,
    val dump: String = "",
    val className: String = "",
    val methods: Int = 0,
    val fields: Int = 0,
    val error: String? = null
) {
    fun summary(): String =
        if (!ok) "Class" else "$className · ${fields} 字段 · ${methods} 方法"
}

/**
 * Java class 结构解析。
 *
 * 只解到「能看懂」这一层：常量池、访问标志、父类、接口、字段与方法表。
 * 方法体不解字节码 —— 反编译需要完整指令表，那是另一个量级；这里给的是
 * 方法签名与属性（Code 长度、异常表大小），足够判断一个 class 里有什么。
 */
private fun parseClass(file: File): ClassState {
    return runCatching {
        DataInputStream(file.inputStream().buffered()).use { din ->
            val magic = din.readInt()
            if (magic != 0xCAFEBABE.toInt()) {
                return ClassState(ok = false, error = "不是有效的 class 文件（魔数不匹配）")
            }
            val minor = din.readUnsignedShort()
            val major = din.readUnsignedShort()
            val poolCount = din.readUnsignedShort()
            val utf8 = HashMap<Int, String>()
            val classNameIdx = HashMap<Int, Int>()
            val natName = HashMap<Int, Int>()
            val natDesc = HashMap<Int, Int>()
            var i = 1
            while (i < poolCount) {
                when (val tag = din.readUnsignedByte()) {
                    1 -> utf8[i] = din.readUTF()
                    7 -> classNameIdx[i] = din.readUnsignedShort()
                    8, 16, 19, 20 -> din.skipBytes(2)
                    15 -> din.skipBytes(3)
                    3, 4, 9, 10, 11, 12, 17, 18 -> {
                        if (tag == 12) {
                            natName[i] = din.readUnsignedShort()
                            natDesc[i] = din.readUnsignedShort()
                        } else din.skipBytes(4)
                    }
                    5, 6 -> {
                        din.skipBytes(8)
                        i++
                    }
                    else -> din.skipBytes(2)
                }
                i++
            }
            fun utf(idx: Int): String = utf8[idx] ?: "#$idx"
            fun cls(idx: Int): String = utf8[classNameIdx[idx] ?: -1] ?: "#$idx"

            val access = din.readUnsignedShort()
            val thisClass = cls(din.readUnsignedShort())
            val superClass = cls(din.readUnsignedShort())
            val interfaceCount = din.readUnsignedShort()
            val interfaces = List(interfaceCount) { cls(din.readUnsignedShort()) }

            val sb = StringBuilder()
            sb.append("class ").append(thisClass.replace('/', '.')).append('\n')
            sb.append("  编译版本  ").append(major).append('.').append(minor)
                .append("（Java ").append(major - 44).append("）\n")
            sb.append("  访问标志  0x").append(Integer.toHexString(access))
                .append(' ').append(accessFlags(access)).append('\n')
            sb.append("  父类      ").append(superClass.replace('/', '.')).append('\n')
            if (interfaces.isNotEmpty()) {
                sb.append("  接口      ").append(interfaces.joinToString { it.replace('/', '.') }).append('\n')
            }
            sb.append('\n')

            val fieldCount = din.readUnsignedShort()
            sb.append("字段（$fieldCount）\n")
            repeat(fieldCount) {
                val fAccess = din.readUnsignedShort()
                val name = utf(din.readUnsignedShort())
                val desc = utf(din.readUnsignedShort())
                skipAttributes(din)
                sb.append("  ").append(typeOf(desc)).append(' ').append(name)
                    .append("   [").append(accessFlags(fAccess)).append("]\n")
            }

            val methodCount = din.readUnsignedShort()
            sb.append("\n方法（$methodCount）\n")
            repeat(methodCount) {
                val mAccess = din.readUnsignedShort()
                val name = utf(din.readUnsignedShort())
                val desc = utf(din.readUnsignedShort())
                val attrCount = din.readUnsignedShort()
                var codeLen = -1
                repeat(attrCount) {
                    val attrName = utf(din.readUnsignedShort())
                    val len = din.readInt()
                    if (attrName == "Code") {
                        // 跳过 max_stack / max_locals，读 code_length
                        din.skipBytes(4)
                        codeLen = din.readInt()
                        // 把剩下的属性内容整体跳过（已读 8 字节）
                        din.skipBytes((len - 8).coerceAtLeast(0))
                    } else {
                        din.skipBytes(len)
                    }
                }
                sb.append("  ").append(name).append(humanDesc(desc))
                    .append("   [").append(accessFlags(mAccess)).append("]")
                if (codeLen >= 0) sb.append("  code ").append(codeLen).append("B")
                sb.append('\n')
            }
            ClassState(
                ok = true,
                dump = sb.toString(),
                className = thisClass.replace('/', '.'),
                methods = methodCount,
                fields = fieldCount
            )
        }
    }.getOrElse { ClassState(ok = false, error = it.message ?: "解析失败") }
}

private fun skipAttributes(din: DataInputStream) {
    val n = din.readUnsignedShort()
    repeat(n) {
        din.readUnsignedShort()
        val len = din.readInt()
        din.skipBytes(len)
    }
}

private fun accessFlags(v: Int): String = buildList {
    if (v and 0x0001 != 0) add("public")
    if (v and 0x0002 != 0) add("private")
    if (v and 0x0004 != 0) add("protected")
    if (v and 0x0008 != 0) add("static")
    if (v and 0x0010 != 0) add("final")
    if (v and 0x0400 != 0) add("abstract")
    if (v and 0x0200 != 0) add("interface")
    if (v and 0x1000 != 0) add("synthetic")
}.joinToString(" ").ifEmpty { "package" }

private fun typeOf(desc: String): String {
    val dims = desc.takeWhile { it == '[' }.length
    val base = desc.drop(dims)
    val t = when (base.firstOrNull()) {
        'B' -> "byte"; 'C' -> "char"; 'D' -> "double"; 'F' -> "float"
        'I' -> "int"; 'J' -> "long"; 'S' -> "short"; 'Z' -> "boolean"; 'V' -> "void"
        'L' -> base.removePrefix("L").removeSuffix(";").replace('/', '.')
        else -> base
    }
    return t + "[]".repeat(dims)
}

private fun humanDesc(desc: String): String {
    val inside = desc.substringAfter('(').substringBefore(')')
    val ret = desc.substringAfter(')')
    val args = buildList {
        var i = 0
        while (i < inside.length) {
            var j = i
            while (j < inside.length && inside[j] == '[') j++
            if (j < inside.length && inside[j] == 'L') {
                j = inside.indexOf(';', j).let { if (it < 0) inside.length - 1 else it }
            }
            if (j >= inside.length) break
            add(typeOf(inside.substring(i, min(j + 1, inside.length))))
            i = j + 1
        }
    }
    return "(${args.joinToString(", ")}) → ${typeOf(ret)}"
}

private fun classLineColor(line: String, c: com.suibian.sunfile.ui.theme.SunPalette): Color = when {
    line.startsWith("class ") -> c.CodeKeyword
    line.startsWith("字段") || line.startsWith("方法") -> c.FileName
    line.isBlank() -> c.TextTertiary
    else -> c.TextPrimary
}

// ---------------------------------------------------------------- Apks

@Composable
fun ApksScreen(file: File, onClose: () -> Unit, onOpenZip: (File) -> Unit) {
    val entries by produceState(initialValue = emptyList<ZipRow>(), file) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                ZipFile(file).use { z ->
                    z.entries().toList().map {
                        ZipRow(it.name, it.size, it.compressedSize, it.isDirectory)
                    }
                }
            }.getOrDefault(emptyList())
        }
    }
    val total = entries.filter { !it.dir }.sumOf { it.size }

    OverlayShell(
        title = file.name,
        subtitle = "${entries.count { !it.dir }} 项 · ${Fmt.size(total)}",
        onClose = onClose,
        actions = {
            Text(
                "用压缩包打开",
                color = SunColors.Accent,
                fontSize = 12.sp,
                modifier = Modifier
                    .clip(SunShapes.Small)
                    .clickable { onOpenZip(file) }
                    .padding(horizontal = 9.dp, vertical = 6.dp)
            )
        }
    ) {
        if (entries.isEmpty()) {
            EmptyState("读不出分卷信息")
        } else {
            LazyColumn(
                Modifier.fillMaxSize().padding(horizontal = 12.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 10.dp)
            ) {
                items(entries) { row ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (row.dir) Color.Transparent else SunColors.Surface1)
                            .padding(horizontal = 10.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            row.name,
                            color = if (row.dir) SunColors.TextSecondary else SunColors.FileName,
                            fontSize = 11.sp,
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (row.dir) "" else Fmt.size(row.size),
                            color = SunColors.FileMeta,
                            fontSize = 9.5.sp,
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace
                        )
                    }
                }
            }
        }
    }
}

private data class ZipRow(val name: String, val size: Long, val packed: Long, val dir: Boolean)

// ---------------------------------------------------------------- Linux 脚本

@Composable
fun ScriptScreen(file: File, onClose: () -> Unit) {
    val state by produceState(initialValue = ScriptState(), file) {
        value = withContext(Dispatchers.IO) {
            val r = Shell.runScript("cd '${file.parent ?: "/"}' && sh '${file.name}'", timeoutMs = 30_000)
            ScriptState(
                output = (r.out + if (r.err.isNotBlank()) "\n" + r.err else "").trim(),
                code = r.code
            )
        }
    }

    OverlayShell(
        title = file.name,
        subtitle = if (state.output.isEmpty() && state.code == 0) "正在执行…" else "退出码 ${state.code}",
        onClose = onClose
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(12.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xFF07080A))
        ) {
            Text(
                "$ ${file.name}",
                color = Color(0xFF7AD17A),
                fontSize = 11.sp,
                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                modifier = Modifier.padding(12.dp)
            )
            androidx.compose.foundation.layout.Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 4.dp)
            ) {
                Text(
                    state.output.ifBlank { "（无输出）" },
                    color = Color(0xFFD8DEE9),
                    fontSize = 10.5.sp,
                    lineHeight = 16.sp,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace
                )
            }
        }
    }
}

private data class ScriptState(
    val output: String = "",
    val code: Int = 0,
    val running: Boolean = false
)

// ---------------------------------------------------------------- 插件信息

@Composable
fun PluginInfoScreen(file: File, onClose: () -> Unit) {
    val rows by produceState(initialValue = emptyList<Pair<String, String>>(), file) {
        value = withContext(Dispatchers.IO) { readPluginInfo(file) }
    }
    OverlayShell(
        title = file.name,
        subtitle = "插件包",
        onClose = onClose
    ) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp)) {
            CardBlock("插件信息") {
                if (rows.isEmpty()) {
                    InfoLine("类型", "无法识别的插件包")
                    InfoLine("大小", Fmt.size(file.length()))
                } else {
                    rows.forEach { (k, v) -> InfoLine(k, v, mono = v.length > 40) }
                }
            }
        }
    }
}

private fun readPluginInfo(file: File): List<Pair<String, String>> {
    val out = ArrayList<Pair<String, String>>()
    runCatching {
        ZipFile(file).use { zip ->
            out.add("大小" to Fmt.size(file.length()))
            out.add("条目" to zip.size().toString())
            listOf("plugin-info", "plugin.json", "info.json", "manifest.json", "mtp.json")
                .forEach { name ->
                    val e = zip.getEntry(name) ?: return@forEach
                    val text = zip.getInputStream(e).use { it.readBytes().toString(Charsets.UTF_8) }
                    out.add(name to text.take(1200))
                }
            val dex = zip.entries().toList().count { it.name.endsWith(".dex") }
            if (dex > 0) out.add("Dex" to "$dex 个")
            val so = zip.entries().toList().count { it.name.endsWith(".so") }
            if (so > 0) out.add("原生库" to "$so 个")
        }
    }
    return out
}

// ---------------------------------------------------------------- 对比：挑第二个文件

@Composable
fun ComparePickerScreen(
    source: File,
    onClose: () -> Unit,
    onPick: (File) -> Unit
) {
    val dir = source.parentFile
    val files by produceState(initialValue = emptyList<File>(), source) {
        value = withContext(Dispatchers.IO) {
            dir?.listFiles()?.filter { it.isFile && it.absolutePath != source.absolutePath }
                ?.sortedWith(compareBy({ it.name.lowercase() }))
                ?: emptyList()
        }
    }

    OverlayShell(
        title = "选择对比文件",
        subtitle = "以「${source.name}」为一边，挑另一边",
        onClose = onClose
    ) {
        if (files.isEmpty()) {
            EmptyState("这个目录里没有别的文件")
        } else {
            LazyColumn(
                Modifier.fillMaxSize().padding(horizontal = 12.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 10.dp)
            ) {
                items(files) { f ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(bottom = 5.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .background(SunColors.Surface1)
                            .clickable { onPick(f) }
                            .padding(horizontal = 12.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            f.name,
                            color = SunColors.FileName,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            Fmt.size(f.length()),
                            color = SunColors.FileMeta,
                            fontSize = 9.5.sp,
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace
                        )
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- 公共小件

@Composable
private fun CardBlock(title: String, content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(SunColors.Surface1)
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Text(
            title,
            color = SunColors.FileName,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(bottom = 8.dp)
        )
        content()
    }
}

@Composable
private fun InfoLine(label: String, value: String, mono: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(label, color = SunColors.TextTertiary, fontSize = 10.5.sp, modifier = Modifier.width(76.dp))
        Text(
            value,
            color = SunColors.TextPrimary,
            fontSize = 11.sp,
            lineHeight = 16.sp,
            fontFamily = if (mono) androidx.compose.ui.text.font.FontFamily.Monospace else FontFamily.Default,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun EmptyState(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text, color = SunColors.TextTertiary, fontSize = 12.sp)
    }
}

private fun copyText(context: android.content.Context, text: String) {
    val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
        as android.content.ClipboardManager
    cm.setPrimaryClip(android.content.ClipData.newPlainText("text", text))
    android.widget.Toast.makeText(context, "已复制", android.widget.Toast.LENGTH_SHORT).show()
}

// ---------------------------------------------------------------- 导入签名

/**
 * 导入的签名库。
 *
 * 只做「收进来 + 记住别名」：文件原样复制到应用私有目录，元信息写一份 JSON。
 * 真正的签名仍由内置密钥完成 —— 用外部 keystore 签名需要完整的 PKCS#12 解析
 * 与 apksigner 等价实现，那是另一个工程；这里保证导入、查看、导出都可用。
 */
object SigningStore {

    data class Entry(
        val name: String,
        val alias: String,
        val storePass: String,
        val keyPass: String,
        val importedAt: Long,
        val size: Long
    )

    fun dir(context: android.content.Context): File =
        File(context.filesDir, "signing").apply { mkdirs() }

    fun list(context: android.content.Context): List<Entry> {
        val f = File(dir(context), "index.json")
        if (!f.exists()) return emptyList()
        return runCatching {
            val arr = org.json.JSONArray(f.readText())
            List(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                Entry(
                    name = o.optString("name"),
                    alias = o.optString("alias"),
                    storePass = o.optString("storePass"),
                    keyPass = o.optString("keyPass"),
                    importedAt = o.optLong("importedAt"),
                    size = o.optLong("size")
                )
            }
        }.getOrDefault(emptyList())
    }

    fun import(
        context: android.content.Context,
        file: File,
        alias: String,
        storePass: String,
        keyPass: String
    ): Boolean = runCatching {
        val target = File(dir(context), file.name)
        file.copyTo(target, overwrite = true)
        val entries = list(context).filterNot { it.name == file.name } + Entry(
            name = file.name,
            alias = alias,
            storePass = storePass,
            keyPass = keyPass,
            importedAt = System.currentTimeMillis(),
            size = target.length()
        )
        val arr = org.json.JSONArray()
        entries.forEach { e ->
            arr.put(
                org.json.JSONObject().apply {
                    put("name", e.name)
                    put("alias", e.alias)
                    put("storePass", e.storePass)
                    put("keyPass", e.keyPass)
                    put("importedAt", e.importedAt)
                    put("size", e.size)
                }
            )
        }
        File(dir(context), "index.json").writeText(arr.toString())
        true
    }.getOrDefault(false)

    fun remove(context: android.content.Context, name: String): Boolean = runCatching {
        File(dir(context), name).delete()
        val entries = list(context).filterNot { it.name == name }
        val arr = org.json.JSONArray()
        entries.forEach { e ->
            arr.put(
                org.json.JSONObject().apply {
                    put("name", e.name)
                    put("alias", e.alias)
                    put("storePass", e.storePass)
                    put("keyPass", e.keyPass)
                    put("importedAt", e.importedAt)
                    put("size", e.size)
                }
            )
        }
        File(dir(context), "index.json").writeText(arr.toString())
        true
    }.getOrDefault(false)
}

/** 导入签名：填别名与两个密码，确认后复制进签名库 */
@Composable
fun SignImportDialog(
    file: File,
    onDismiss: () -> Unit,
    onDone: () -> Unit
) {
    val context = LocalContext.current
    var alias by remember { mutableStateOf("") }
    var storePass by remember { mutableStateOf("") }
    var keyPass by remember { mutableStateOf("") }
    var show by remember { mutableStateOf(false) }

    com.suibian.sunfile.ui.components.SunAlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SunColors.Surface4,
        shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
        title = {
            Column {
                Text(
                    "导入签名",
                    color = SunColors.TextPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    file.name,
                    color = SunColors.TextTertiary,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Field("别名", alias) { alias = it }
                Spacer(Modifier.height(8.dp))
                Field("库密码", storePass, password = !show) { storePass = it }
                Spacer(Modifier.height(8.dp))
                Field("密钥密码", keyPass, password = !show) { keyPass = it }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (show) "隐藏密码" else "显示密码",
                        color = SunColors.TextTertiary,
                        fontSize = 10.sp,
                        modifier = Modifier
                            .clip(SunShapes.Small)
                            .clickable { show = !show }
                            .padding(horizontal = 8.dp, vertical = 5.dp)
                    )
                }
                Text(
                    "文件会复制到应用私有目录，卸载后一并删除。密码只用于记录，本机不上传。",
                    color = SunColors.TextTertiary,
                    fontSize = 9.5.sp,
                    lineHeight = 14.sp
                )
            }
        },
        confirmButton = {
            Text(
                "导入",
                color = if (alias.isNotBlank()) SunColors.Accent else SunColors.TextTertiary,
                fontSize = 13.sp,
                modifier = Modifier
                    .clip(SunShapes.Small)
                    .clickable(enabled = alias.isNotBlank()) {
                        val ok = SigningStore.import(context, file, alias, storePass, keyPass)
                        android.widget.Toast.makeText(
                            context,
                            if (ok) "已导入 ${file.name}" else "导入失败",
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                        if (ok) onDone()
                    }
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            )
        },
        dismissButton = {
            Text(
                "取消",
                color = SunColors.TextSecondary,
                fontSize = 13.sp,
                modifier = Modifier
                    .clip(SunShapes.Small)
                    .clickable { onDismiss() }
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            )
        }
    )
}

@Composable
private fun Field(
    label: String,
    value: String,
    password: Boolean = false,
    onChange: (String) -> Unit
) {
    androidx.compose.foundation.text.BasicTextField(
        value = value,
        onValueChange = onChange,
        singleLine = true,
        visualTransformation = if (password) {
            androidx.compose.ui.text.input.PasswordVisualTransformation()
        } else {
            androidx.compose.ui.text.input.VisualTransformation.None
        },
        textStyle = androidx.compose.ui.text.TextStyle(
            color = SunColors.TextPrimary,
            fontSize = 12.sp,
            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace
        ),
        cursorBrush = androidx.compose.ui.graphics.SolidColor(SunColors.Accent),
        modifier = Modifier
            .fillMaxWidth()
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
            .background(SunColors.Surface2)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        decorationBox = { inner ->
            if (value.isEmpty()) {
                Text(
                    label,
                    color = SunColors.TextTertiary,
                    fontSize = 11.sp,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace
                )
            }
            inner()
        }
    )
}

// ---------------------------------------------------------------- 用其他应用打开

/** 一个能接收该文件的已安装应用 */
data class ExternalApp(
    val label: String,
    val pkg: String,
    val activity: String,
    val icon: android.graphics.drawable.Drawable?,
    /** true 表示通过 ACTION_SEND 分享过去，而不是 ACTION_VIEW 直接打开 */
    val share: Boolean
)

/**
 * 「用其他应用打开」的选择面板。
 *
 * 系统选择器只列声明了对应 MIME 的应用，很多能用的工具（文本编辑器、压缩包管理器）
 * 不会出现在里面。这里把两条路都摆出来：上面前者按 ACTION_VIEW 精确匹配，
 * 下面则把文件以 ACTION_SEND 递给任意应用 —— 等于「选哪个都行」。
 */
@Composable
fun ExternalAppSheet(
    file: File,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val apps by produceState(initialValue = emptyList<ExternalApp>(), file) {
        value = withContext(Dispatchers.IO) { queryExternalApps(context, file) }
    }

    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            Modifier
                .sunDialogFrame()
                .clip(RoundedCornerShape(com.suibian.sunfile.ui.components.DialogSpec.Radius))
                .background(SunColors.Surface4)
                .padding(bottom = 8.dp)
        ) {
            Column(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 16.dp)) {
                Text("用其他应用打开", color = SunColors.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                Text(
                    file.name,
                    color = SunColors.TextTertiary,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            LazyColumn(
                Modifier
                    .fillMaxWidth()
                    .height(420.dp)
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            ) {
                items(apps) { app ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(bottom = 4.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                launchExternal(context, file, app)
                                onDismiss()
                            }
                            .padding(horizontal = 10.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
                            val d = app.icon
                            if (d != null) {
                                androidx.compose.foundation.Image(
                                    bitmap = d.toBitmap().asImageBitmap(),
                                    contentDescription = null,
                                    modifier = Modifier.size(28.dp)
                                )
                            } else {
                                Box(
                                    Modifier
                                        .size(28.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(SunColors.Surface3)
                                )
                            }
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                app.label,
                                color = SunColors.TextPrimary,
                                fontSize = 12.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                if (app.share) "分享给 ${app.pkg}" else app.pkg,
                                color = SunColors.TextTertiary,
                                fontSize = 9.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun queryExternalApps(context: android.content.Context, file: File): List<ExternalApp> {
    val pm = context.packageManager
    val mime = com.suibian.sunfile.data.FileRepo.mimeOf(file)
    val out = LinkedHashMap<String, ExternalApp>()

    // 1) 能直接 VIEW 这个 MIME 的应用
    runCatching {
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(
            androidx.core.content.FileProvider.getUriForFile(
                context, context.packageName + ".fileprovider", file
            ),
            mime
        )
        pm.queryIntentActivities(intent, 0).forEach { ri ->
            val pkg = ri.activityInfo.packageName
            if (pkg == context.packageName) return@forEach
            out[pkg + "/" + ri.activityInfo.name] = ExternalApp(
                label = ri.loadLabel(pm).toString(),
                pkg = pkg,
                activity = ri.activityInfo.name,
                icon = runCatching { ri.loadIcon(pm) }.getOrNull(),
                share = false
            )
        }
    }

    // 2) 所有能收 ACTION_SEND 的应用 —— 这就是「任意应用」
    runCatching {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, androidx.core.content.FileProvider.getUriForFile(
                context, context.packageName + ".fileprovider", file
            ))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        pm.queryIntentActivities(send, 0).forEach { ri ->
            val pkg = ri.activityInfo.packageName
            if (pkg == context.packageName) return@forEach
            val key = pkg + "/" + ri.activityInfo.name
            if (out.containsKey(key)) return@forEach
            out[key] = ExternalApp(
                label = ri.loadLabel(pm).toString(),
                pkg = pkg,
                activity = ri.activityInfo.name,
                icon = runCatching { ri.loadIcon(pm) }.getOrNull(),
                share = true
            )
        }
    }
    return out.values.sortedWith(compareBy({ it.share }, { it.label.lowercase() }))
}

private fun launchExternal(context: android.content.Context, file: File, app: ExternalApp) {
    runCatching {
        val uri = androidx.core.content.FileProvider.getUriForFile(
            context, context.packageName + ".fileprovider", file
        )
        val mime = com.suibian.sunfile.data.FileRepo.mimeOf(file)
        val intent = if (app.share) {
            Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uri)
                setPackage(app.pkg)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime)
                setClassName(app.pkg, app.activity)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }.onFailure {
        android.widget.Toast.makeText(
            context, "打开失败：${it.message}", android.widget.Toast.LENGTH_SHORT
        ).show()
    }
}

private fun android.graphics.drawable.Drawable.toBitmap(): android.graphics.Bitmap {
    if (this is android.graphics.drawable.BitmapDrawable) {
        bitmap?.let { return it }
    }
    val w = intrinsicWidth.coerceAtLeast(1)
    val h = intrinsicHeight.coerceAtLeast(1)
    val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bmp)
    setBounds(0, 0, w, h)
    draw(canvas)
    return bmp
}
