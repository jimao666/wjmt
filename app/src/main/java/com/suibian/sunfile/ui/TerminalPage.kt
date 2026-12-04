package com.suibian.sunfile.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.suibian.sunfile.data.Shell
import com.suibian.sunfile.data.ShellEngine
import com.suibian.sunfile.data.term.ATTR_BOLD
import com.suibian.sunfile.data.term.ATTR_DIM
import com.suibian.sunfile.data.term.ATTR_INVERSE
import com.suibian.sunfile.data.term.ATTR_ITALIC
import com.suibian.sunfile.data.term.ATTR_STRIKE
import com.suibian.sunfile.data.term.ATTR_UNDERLINE
import com.suibian.sunfile.data.term.COLOR_DEFAULT
import com.suibian.sunfile.data.term.TermLine
import com.suibian.sunfile.data.term.TerminalSession
import com.suibian.sunfile.ui.theme.Mt
import com.suibian.sunfile.ui.theme.SunColors
import com.suibian.sunfile.ui.theme.SunShapes
import kotlinx.coroutines.launch

/**
 * 终端会话的宿主。
 *
 * 会话放在页面外，退出终端回到文件列表再进来，历史与运行中的进程都还在，
 * 这一点与 Termux / ZeroTermux 的行为一致。
 */
private object TermSessions {
    private val _list = mutableStateListOf<TerminalSession>()
    val list: List<TerminalSession> get() = _list
    var active by mutableIntStateOf(0)
    private var seq = 1
    /** 字号是全局偏好：关掉页面再进来、新建会话都沿用 */
    var fontSize by mutableIntStateOf(13)

    fun add(context: Context, cols: Int = 80, rows: Int = 24): TerminalSession {
        val s = TerminalSession(seq++, context.applicationContext, cols, rows)
        s.start()
        _list.add(s)
        active = _list.lastIndex
        return s
    }

    fun close(index: Int) {
        val s = _list.getOrNull(index) ?: return
        s.close()
        _list.removeAt(index)
        if (_list.isEmpty()) {
            active = 0
        } else {
            active = active.coerceIn(0, _list.lastIndex)
        }
    }

    fun closeAll() {
        _list.forEach { it.close() }
        _list.clear()
        active = 0
    }
}

// ZeroTermux 的默认观感：纯黑底、浅灰字、绿色提示符。
// 刻意不跟随应用主题 —— 终端保持黑底既是行业惯例，OLED 上也更省电。
private val TermBg = Color(0xFF000000)
private val TermFg = Color(0xFFE4E4E6)
private val TermTabBg = Color(0xFF0D0D0F)
private val TermPrompt = Color(0xFF7AD17A)

@Composable
fun TerminalPage(
    onBack: () -> Unit,
    onOpenPath: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // 有 Root / Shizuku 时终端会以 shell 身份运行（行模式），否则退回应用自己的 uid
    val engine = Shell.engine

    // 终端永远是深底，顶栏也跟着深色走：浅色顶栏压在黑画布上会显得「串页」
    val chromeFg = Color(0xFFE9EFF8)
    val chromeMuted = Color(0xFF93A0B4)
    val chromeAccent = if (SunColors.dark) SunColors.Accent else SunColors.Neon

    val sessions: SnapshotStateList<TerminalSession> = TermSessions.list as SnapshotStateList<TerminalSession>
    val activeIndex = TermSessions.active
    val session = sessions.getOrNull(activeIndex)

    var tick by remember { mutableIntStateOf(0) }
    var fontSize by remember { mutableIntStateOf(TermSessions.fontSize) }
    LaunchedEffect(fontSize) { TermSessions.fontSize = fontSize }
    var showMenu by remember { mutableStateOf(false) }
    var showSessions by remember { mutableStateOf(false) }
    var ctrlArmed by remember { mutableStateOf(false) }
    var altArmed by remember { mutableStateOf(false) }
    var kbVisible by remember { mutableStateOf(false) }

    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }
    var field by remember { mutableStateOf(TextFieldValue("")) }
    // 已经发给 shell 的本地镜像：用来算「新增 / 删除」的差集，退格才能真的删字
    var sent by remember { mutableStateOf("") }

    val measurer = rememberTextMeasurer(cacheSize = 1024)
    val density = LocalDensity.current
    val textStyle = remember(fontSize) {
        TextStyle(
            color = TermFg,
            fontSize = fontSize.sp,
            fontFamily = FontFamily.Monospace,
            lineHeight = (fontSize * 1.24f).sp
        )
    }
    val cellW = remember(fontSize, measurer) {
        measurer.measure("M", textStyle).size.width.toFloat().coerceAtLeast(1f)
    }
    val cellH = with(density) { (fontSize * 1.24f).sp.toPx() }

    var viewW by remember { mutableIntStateOf(0) }
    var viewH by remember { mutableIntStateOf(0) }

    LaunchedEffect(viewW, viewH, cellW, cellH, activeIndex) {
        if (viewW <= 0 || viewH <= 0) return@LaunchedEffect
        val cols = (viewW / cellW).toInt().coerceIn(20, 400)
        val rows = (viewH / cellH).toInt().coerceIn(4, 300)
        // 首帧先量屏幕再起进程：pty 的窗口尺寸从第一条命令起就是对的
        if (sessions.isEmpty()) {
            TermSessions.add(context, cols, rows)
        } else {
            sessions.getOrNull(activeIndex)?.resize(cols, rows)
        }
        tick++
    }

    // 输出不是每字节都触发重组：40ms 一次，滚动与重绘都够顺
    // 跟的是会话对象本身：关掉一个再新建时下标的指向会变，绑下标会读到旧会话
    LaunchedEffect(session) {
        while (true) {
            kotlinx.coroutines.delay(40)
            val s = session ?: continue
            tick = s.buffer.revision
        }
    }

    fun send(text: String) {
        session?.write(text)
        session?.buffer?.scrollToBottom()
    }

    fun sendKey(code: String) {
        val out = when {
            ctrlArmed && code.length == 1 -> {
                val c = code[0].uppercaseChar()
                if (c in 'A'..'Z') ((c.code - 64).toChar()).toString() else code
            }
            altArmed -> "\u001b$code"
            else -> code
        }
        ctrlArmed = false
        altArmed = false
        send(out)
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(TermBg)
            .navigationBarsPadding()
            .imePadding()
    ) {
        // ---------------- 顶栏 ----------------
        Row(
            Modifier
                .fillMaxWidth()
                .background(TermTabBg)
                .statusBarsPadding()
                .height(Mt.BarHeight)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(46.dp)) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    "返回",
                    tint = chromeFg,
                    modifier = Modifier.size(21.dp)
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    "终端",
                    color = chromeFg,
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    if (sessions.size > 1) "会话 ${activeIndex + 1}/${sessions.size} · ${engine.label}" else engine.label,
                    color = chromeMuted,
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1
                )
            }
            Text(
                "${fontSize}sp",
                color = chromeMuted,
                fontSize = 9.5.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier
                    .clip(SunShapes.Small)
                    .clickable { fontSize = (fontSize + 1).coerceAtMost(22) }
                    .padding(horizontal = 7.dp, vertical = 5.dp)
            )
            IconButton(onClick = { TermSessions.add(context) }, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Outlined.Add, "新建会话", tint = chromeFg, modifier = Modifier.size(20.dp))
            }
            Box {
                IconButton(onClick = { showMenu = true }, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Outlined.MoreVert, "更多", tint = chromeFg, modifier = Modifier.size(20.dp))
                }
                DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                        MenuAction("复制屏幕") {
                            showMenu = false
                            session?.let { copyToClipboard(context, it.buffer.screenText()) }
                        }
                        MenuAction("复制全部") {
                            showMenu = false
                            session?.let { copyToClipboard(context, it.buffer.allText()) }
                        }
                        MenuAction("粘贴") {
                            showMenu = false
                            pasteFromClipboard(context)?.let { send(it) }
                        }
                        MenuAction("清屏") {
                            showMenu = false
                            session?.buffer?.clearAll()
                            tick++
                        }
                        MenuAction("发送 Ctrl+C") {
                            showMenu = false
                            send("\u0003")
                        }
                        MenuAction("发送 Ctrl+D") {
                            showMenu = false
                            send("\u0004")
                        }
                        MenuAction("字号 +") { showMenu = false; fontSize = (fontSize + 1).coerceAtMost(22) }
                        MenuAction("字号 −") { showMenu = false; fontSize = (fontSize - 1).coerceAtLeast(8) }
                        MenuAction("重新连接") {
                            showMenu = false
                            session?.restart(); tick++
                        }
                        MenuAction(
                            if (Shell.privileged) "以特权身份重开（当前已授权）" else "提权并读取根目录"
                        ) {
                            showMenu = false
                            scope.launch {
                                if (!Shell.privileged) {
                                    val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                        Shell.requestAuto() != com.suibian.sunfile.data.ShellEngine.NATIVE
                                    }
                                    if (!ok) {
                                        Toast.makeText(
                                            context,
                                            "未获得 Root / Shizuku，仍以应用身份运行",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                                session?.restart()
                                tick++
                            }
                        }
                        MenuAction("在文件管理中打开当前目录") {
                            showMenu = false
                            session?.let { onOpenPath(it.cwd()) }
                        }
                        MenuAction("关闭当前会话") {
                            showMenu = false
                            TermSessions.close(activeIndex)
                            // 关掉最后一个会话就补一个新的：否则画布停在「正在启动…」不动
                            if (TermSessions.list.isEmpty()) TermSessions.add(context)
                            tick++
                        }
                    if (sessions.size > 1) {
                        MenuAction("切换会话") {
                            showMenu = false
                            showSessions = true
                        }
                    }
                }
            }
        }

        // ---------------- 会话标签 ----------------
        // ZeroTermux / Termux 的多会话就是这一条：横排标签，点一下切过去，
        // 长按关掉。只有一个会话时也保留，「+」永远是右手拇指的位置。
        Row(
            Modifier
                .fillMaxWidth()
                .background(TermTabBg)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 4.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            sessions.forEachIndexed { i, s ->
                val on = i == activeIndex
                Row(
                    Modifier
                        .padding(end = 4.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (on) Color(0xFF1C1C20) else Color.Transparent)
                        .clickable { TermSessions.active = i; tick++ }
                        .padding(horizontal = 9.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        if (on) "●" else "○",
                        color = if (on) chromeAccent else Color(0xFF5A5A60),
                        fontSize = 8.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        // 用 OSC 标题而不是 cwd()：后者要扫一遍屏幕文本，
                        // 40ms 一帧的重组里不能干这个
                        "${i + 1}: ${s.buffer.title.ifBlank { "会话 ${i + 1}" }}",
                        color = if (on) TermFg else Color(0xFF8A8A92),
                        fontSize = 10.5.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1
                    )
                }
            }
            Text(
                "+",
                color = Color(0xFF9A9AA2),
                fontSize = 13.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier
                    .clip(RoundedCornerShape(5.dp))
                    .clickable { TermSessions.add(context); tick++ }
                    .padding(horizontal = 9.dp, vertical = 3.dp)
            )
        }

        // 未提权时给一条常驻提示：终端仍是应用身份，/data 等目录读不到。
        // 点「提权」授权 Shizuku / Root 后，会话会以特权身份重开。
        if (!Shell.privileged) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF15171C))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "应用身份 · /data 等目录受限",
                    color = Color(0xFF9AA3B2),
                    fontSize = 9.5.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    "提权",
                    color = chromeAccent,
                    fontSize = 10.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(5.dp))
                        .background(Color(0xFF232830))
                        .clickable {
                            scope.launch {
                                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    Shell.requestAuto()
                                }
                                session?.restart()
                                tick++
                            }
                        }
                        .padding(horizontal = 9.dp, vertical = 4.dp)
                )
            }
        }

        // ---------------- 终端画面 ----------------
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .onSizeChanged { s -> viewW = s.width; viewH = s.height }
        ) {
            if (session == null) {
                Text(
                    "正在启动…",
                    color = SunColors.TextTertiary,
                    fontSize = 11.sp,
                    modifier = Modifier.align(Alignment.Center)
                )
            } else {
                TerminalCanvas(
                    session = session,
                    measurer = measurer,
                    textStyle = textStyle,
                    cellW = cellW,
                    cellH = cellH,
                    tick = tick,
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(session) {
                            detectTapGestures(
                                onTap = {
                                    focus.requestFocus()
                                    keyboard?.show()
                                    kbVisible = true
                                },
                                onLongPress = {
                                    copyToClipboard(context, session.buffer.screenText())
                                    toast(context, "已复制当前屏幕")
                                }
                            )
                        }
                        .pointerInput(session) {
                            var acc = 0f
                            detectDragGestures { change, drag ->
                                acc += drag.y
                                val step = (acc / cellH).toInt()
                                if (step != 0) {
                                    session.buffer.scrollBy(-step)
                                    acc -= step * cellH
                                    tick++
                                }
                                change.consume()
                            }
                        }
                )
                // 只在「真的退出过」时提示，启动中的一瞬间不打扰
                if (!session.running && (session.exitCode != null || session.lastError != null)) {
                    Row(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 10.dp)
                            .clip(SunShapes.Pill)
                            .background(Color(0xE61A1A1F))
                            .clickable {
                                session.start()
                                tick++
                            }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            session.lastError?.let { "已退出：$it · 点此重连" }
                                ?: "会话已退出 · 点此重连",
                            color = Color(0xFFFFB4A8),
                            fontSize = 10.5.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        // ---------------- 扩展键行 ----------------
        Row(
            Modifier
                .fillMaxWidth()
                .background(Color(0xFF0D0D0F))
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            KeyCap("ESC") { sendKey("\u001b") }
            KeyCap("CTRL", armed = ctrlArmed) { ctrlArmed = !ctrlArmed; altArmed = false }
            KeyCap("ALT", armed = altArmed) { altArmed = !altArmed; ctrlArmed = false }
            KeyCap("TAB") { sendKey("\t") }
            KeyCap("↑") { sendKey("\u001b[A") }
            KeyCap("↓") { sendKey("\u001b[B") }
            KeyCap("→") { sendKey("\u001b[C") }
            KeyCap("←") { sendKey("\u001b[D") }
            KeyCap("HOME") { sendKey("\u001b[H") }
            KeyCap("END") { sendKey("\u001b[F") }
            KeyCap("PGUP") { sendKey("\u001b[5~") }
            KeyCap("PGDN") { sendKey("\u001b[6~") }
            KeyCap("-") { sendKey("-") }
            KeyCap("/") { sendKey("/") }
            KeyCap("|") { sendKey("|") }
            KeyCap("~") { sendKey("~") }
            KeyCap("*") { sendKey("*") }
            KeyCap("$") { sendKey("$") }
            KeyCap("&") { sendKey("&") }
            KeyCap(";") { sendKey(";") }
            KeyCap("⌫") { sendKey("\u007f") }
            KeyCap("↩") { sendKey("\r") }
        }

        // ---------------- 输入区 ----------------
        Row(
            Modifier
                .fillMaxWidth()
                .background(Color(0xFF0A0A0C))
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "❯",
                color = chromeAccent,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace
            )
            Spacer(Modifier.width(8.dp))
            Box(Modifier.weight(1f)) {
                if (!kbVisible) {
                    Text(
                        "点屏幕开始输入",
                        color = Color(0xFF6A6A70),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                focus.requestFocus()
                                keyboard?.show()
                                kbVisible = true
                            }
                            .padding(vertical = 8.dp)
                    )
                }
                BasicTextField(
                    value = field,
                    onValueChange = { v ->
                        // 组词期间只更新本地，不回显拼音；提交后按差集发送：
                        // 新增字符直接送，退格送 DEL，替换先删后补。
                        if (v.composition == null) {
                            val next = v.text
                            if (next.contains('\n')) {
                                send("\r")
                                field = TextFieldValue("")
                                sent = ""
                            } else {
                                if (next.startsWith(sent)) {
                                    val add = next.substring(sent.length)
                                    if (add.isNotEmpty()) send(add)
                                } else {
                                    var common = 0
                                    while (common < next.length && common < sent.length &&
                                        next[common] == sent[common]
                                    ) common++
                                    val del = sent.length - common
                                    if (del > 0) send("\u007f".repeat(del))
                                    val add = next.substring(common)
                                    if (add.isNotEmpty()) send(add)
                                }
                                sent = next
                                field = v
                            }
                        } else {
                            field = v
                        }
                        kbVisible = true
                    },
                    textStyle = TextStyle(
                        // 文字已经由 shell 回显在终端里；本地只留一个看不见的光标，
                        // 组词时再显示候选文字，避免同一行出现两遍
                        color = if (field.composition != null) TermFg else Color.Transparent,
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace
                    ),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(30.dp)
                        .focusRequester(focus)
                        .onPreviewKeyEvent { e ->
                            if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            when (e.key) {
                                Key.Enter -> {
                                    send("\r")
                                    field = TextFieldValue("")
                                    sent = ""
                                    true
                                }
                                Key.Backspace -> { send("\u007f"); true }
                                Key.Escape -> { send("\u001b"); true }
                                Key.Tab -> { send("\t"); true }
                                Key.DirectionUp -> { send("\u001b[A"); true }
                                Key.DirectionDown -> { send("\u001b[B"); true }
                                Key.DirectionLeft -> { send("\u001b[D"); true }
                                Key.DirectionRight -> { send("\u001b[C"); true }
                                else -> {
                                    val cp = e.utf16CodePoint
                                    if (e.isCtrlPressed && cp in 'a'.code..'z'.code) {
                                        send(((cp - 'a'.code + 1).toChar()).toString())
                                        true
                                    } else false
                                }
                            }
                        }
                )
            }
        }
    }

    // 会话切换菜单
    if (showSessions) {
        com.suibian.sunfile.ui.components.SunAlertDialog(
            onDismissRequest = { showSessions = false },
            containerColor = SunColors.Surface4,
            shape = SunShapes.Dialog,
            title = { Text("会话", color = SunColors.TextPrimary, fontSize = 15.sp) },
            text = {
                Column {
                    sessions.forEachIndexed { i, s ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(SunShapes.Small)
                                .background(if (i == activeIndex) SunColors.AccentSoft else Color.Transparent)
                                .clickable { TermSessions.active = i; showSessions = false }
                                .padding(horizontal = 10.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "${i + 1}",
                                color = SunColors.TextTertiary,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.width(22.dp)
                            )
                            Text(
                                s.title(),
                                color = SunColors.TextPrimary,
                                fontSize = 12.sp,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                if (s.running) "运行中" else "已退出",
                                color = if (s.running) SunColors.Success else SunColors.TextTertiary,
                                fontSize = 9.5.sp
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Text(
                    "新建",
                    color = SunColors.Accent,
                    fontSize = 13.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { TermSessions.add(context); showSessions = false }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                )
            },
            dismissButton = {
                Text(
                    "关闭",
                    color = SunColors.TextSecondary,
                    fontSize = 13.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { showSessions = false }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        )
    }

    DisposableEffect(Unit) {
        onDispose {
            // 页面退出只收键盘，会话保留（和 Termux 一致）
            runCatching { keyboard?.hide() }
        }
    }
}

// ---------------- 画布 ----------------

/**
 * 终端画面：按「行」排版，不按「格」硬贴。
 *
 * 旧实现把每个字符画在 `col * cellW` 的格子里，中英混排必然错位 ——
 * 一个全角字占两格，但字形宽度不等于 2×「M」的宽度，于是同一行越画越歪，
 * 看起来就是乱码。这里改成：整行先排版成一段文本，再从排版结果反查每个
 * 下标的真实 x 坐标，背景块、光标都贴着实测位置画。
 */
@Composable
private fun TerminalCanvas(
    session: TerminalSession,
    measurer: TextMeasurer,
    textStyle: TextStyle,
    cellW: Float,
    cellH: Float,
    tick: Int,
    modifier: Modifier
) {
    var blink by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(530)
            blink = !blink
        }
    }
    val buffer = session.buffer

    Canvas(modifier) {
        // 在绘制阶段读取 tick，输出变化时 Compose 会重画这一层
        val redrawKey = tick
        if (redrawKey < 0) return@Canvas
        val rows = buffer.rows
        val cols = buffer.cols
        val lines = buffer.visibleLines()
        val cursorRow = buffer.cursorViewRow()
        val cursorCol = buffer.cursorColView
        val cursorOn = buffer.cursorVisible && blink && cursorRow >= 0

        // 绘制阶段抛异常会直接闪退；宁可少画一帧，也不能把页面带走
        runCatching {
            for (r in 0 until minOf(rows, lines.size)) {
                drawTermLine(
                    measurer = measurer,
                    line = lines[r],
                    cols = cols,
                    y = r * cellH,
                    h = cellH,
                    style = textStyle,
                    cellW = cellW,
                    cursorCol = if (cursorOn && r == cursorRow) cursorCol else -1
                )
            }
        }

        // 滚动条
        if (buffer.viewOffset > 0) {
            val frac = buffer.viewOffset.toFloat() / (buffer.viewOffset + rows)
            drawRect(
                color = Color.White.copy(alpha = 0.18f),
                topLeft = Offset(size.width - 3.dp.toPx(), 0f),
                size = Size(3.dp.toPx(), size.height * (1f - frac).coerceIn(0.08f, 1f))
            )
        }
    }
}

/** 一行里的样式分段（文本下标区间） */
private class TermRun(val start: Int, val end: Int, val fg: Int, val bg: Int, val attr: Int)

private fun DrawScope.drawTermLine(
    measurer: TextMeasurer,
    line: TermLine,
    cols: Int,
    y: Float,
    h: Float,
    style: TextStyle,
    cellW: Float,
    cursorCol: Int
) {
    val n = minOf(cols, line.cols, line.text.size, line.fg.size, line.bg.size, line.attr.size)
    if (n <= 0) return

    // 1) 组装整行文本，同时记录「第 i 格 → 文本下标」的映射
    val cellIndex = IntArray(n) { -1 }
    val cellLen = IntArray(n) { 0 }
    val full = StringBuilder(n)
    for (i in 0 until n) {
        val cell = line.text[i]
        val s = when {
            cell == null -> " "
            cell.isEmpty() -> null      // 宽字符的后半格：不占文本宽度
            else -> cell
        } ?: continue
        cellIndex[i] = full.length
        cellLen[i] = s.length
        full.append(s)
    }
    if (full.isEmpty()) {
        // 空行也要画光标，否则新提示符所在的行看起来像「没有焦点」
        if (cursorCol == 0) {
            drawRect(
                color = TermFg.copy(alpha = 0.45f),
                topLeft = Offset(0f, y),
                size = Size(cellW, h)
            )
        }
        return
    }

    // 2) 按 SGR 分段（同一段的格子共用一种颜色/样式）
    val runs = ArrayList<TermRun>(10)
    var i = 0
    while (i < n) {
        if (cellIndex[i] < 0) { i++; continue }
        val fg0 = line.fg[i]
        val bg0 = line.bg[i]
        val at0 = line.attr[i].toInt()
        val textStart = cellIndex[i]
        var j = i
        var textEnd = textStart + cellLen[i]
        while (j + 1 < n) {
            val k = j + 1
            if (cellIndex[k] < 0) { j = k; continue }
            if (line.fg[k] != fg0 || line.bg[k] != bg0 || line.attr[k].toInt() != at0) break
            textEnd = cellIndex[k] + cellLen[k]
            j = k
        }
        runs.add(TermRun(textStart, textEnd, fg0, bg0, at0))
        i = j + 1
    }

    // 3) 拼 AnnotatedString：颜色、粗体、下划线都在这里定
    val text = full.toString()
    val annotated = androidx.compose.ui.text.buildAnnotatedString {
        for (run in runs) {
            withStyle(
                androidx.compose.ui.text.SpanStyle(
                    color = fgColorOf(run.fg, run.bg, run.attr),
                    fontWeight = if ((run.attr and ATTR_BOLD) != 0) FontWeight.Bold else FontWeight.Normal,
                    textDecoration = decorationOf(run.attr)
                )
            ) {
                append(text.substring(run.start.coerceIn(0, text.length), run.end.coerceIn(0, text.length)))
            }
        }
    }
    val layout = runCatching {
        measurer.measure(
            text = annotated,
            style = style,
            softWrap = false,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Clip
        )
    }.getOrNull() ?: return

    fun xAt(index: Int): Float = when {
        index <= 0 -> 0f
        index >= annotated.length -> layout.size.width.toFloat()
        else -> runCatching {
            layout.getHorizontalPosition(index, usePrimaryDirection = true)
        }.getOrDefault(index * cellW)
    }

    // 4) 背景块先铺
    for (run in runs) {
        if (run.bg == COLOR_DEFAULT && (run.attr and ATTR_INVERSE) == 0) continue
        val bg = bgColorOf(run.fg, run.bg, run.attr)
        val left = xAt(run.start)
        val right = if (run.end >= annotated.length) layout.size.width.toFloat() else xAt(run.end)
        drawRect(bg, Offset(left, y), Size((right - left).coerceAtLeast(0.5f), h))
    }

    // 5) 光标：半透明方块压在文字下面
    if (cursorCol in 0 until n) {
        val idx = if (cellIndex[cursorCol] >= 0) cellIndex[cursorCol] else {
            // 落在宽字符后半格时，退回到前半格
            var back = cursorCol
            while (back > 0 && cellIndex[back] < 0) back--
            cellIndex[back]
        }
        if (idx >= 0) {
            val left = xAt(idx)
            val right = xAt(idx + 1).let { if (it <= left + 0.5f) left + cellW else it }
            drawRect(
                color = TermFg.copy(alpha = 0.45f),
                topLeft = Offset(left, y),
                size = Size((right - left).coerceAtLeast(cellW * 0.6f), h)
            )
        }
    }

    drawText(layout, topLeft = Offset(0f, y))
}

private fun fgColorOf(fg: Int, bg: Int, attr: Int): Color {
    val base = if (fg == COLOR_DEFAULT) TermFg else Color(fg)
    if ((attr and ATTR_INVERSE) == 0) return base
    return if (bg == COLOR_DEFAULT) TermBg else Color(bg)
}

private fun bgColorOf(fg: Int, bg: Int, attr: Int): Color {
    if ((attr and ATTR_INVERSE) != 0) {
        return if (fg == COLOR_DEFAULT) TermFg else Color(fg)
    }
    return if (bg == COLOR_DEFAULT) Color.Transparent else Color(bg)
}

private fun decorationOf(attr: Int): TextDecoration? = when {
    (attr and ATTR_UNDERLINE) != 0 && (attr and ATTR_STRIKE) != 0 ->
        TextDecoration.combine(listOf(TextDecoration.Underline, TextDecoration.LineThrough))
    (attr and ATTR_UNDERLINE) != 0 -> TextDecoration.Underline
    (attr and ATTR_STRIKE) != 0 -> TextDecoration.LineThrough
    else -> null
}

// ---------------- 小部件 ----------------

@Composable
private fun KeyCap(label: String, armed: Boolean = false, onClick: () -> Unit) {
    Text(
        label,
        color = if (armed) Color.White else Color(0xFFC6C6CC),
        fontSize = 10.sp,
        fontFamily = FontFamily.Monospace,
        modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(if (armed) Color(0xFF2E6E3E) else Color(0xFF1E1E22))
            .clickable { onClick() }
            .padding(horizontal = 8.dp, vertical = 5.dp)
    )
}

@Composable
private fun MenuAction(label: String, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(label, color = SunColors.TextPrimary, fontSize = 12.5.sp) },
        onClick = onClick
    )
}

private fun copyToClipboard(context: Context, text: String) {
    runCatching {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("terminal", text))
    }
}

private fun pasteFromClipboard(context: Context): String? = runCatching {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
}.getOrNull()


