package com.suibian.sunfile.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.mutableLongStateOf
import com.suibian.sunfile.data.PrefsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.DisposableHandle
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONArray
import org.json.JSONObject
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.suibian.sunfile.ui.theme.Mt
import com.suibian.sunfile.ui.theme.SunColors
import com.suibian.sunfile.ui.theme.pageBackground
import com.suibian.sunfile.ui.theme.topBarBackground

/*
 * 小记 AI 助手：界面骨架（对话 / 轨迹 两个标签页）。
 *
 * 支持 OpenAI 兼容接口的流式对话、重试、token 粗略统计，以及本地会话历史。
 */

/** 本地保存的一次会话 */
private data class XiaojiSession(
    val id: Long,
    val title: String,
    val messages: List<XiaojiMessage>,
    val traces: List<XiaojiTrace>
)

private fun loadSessions(sp: android.content.SharedPreferences): List<XiaojiSession> = runCatching {
    val arr = JSONArray(sp.getString("sessions", "[]") ?: "[]")
    (0 until arr.length()).mapNotNull { i ->
        val o = arr.optJSONObject(i) ?: return@mapNotNull null
        val msgs = o.optJSONArray("messages") ?: JSONArray()
        val trs = o.optJSONArray("traces") ?: JSONArray()
        XiaojiSession(
            id = o.optLong("id", 0L),
            title = o.optString("title", "新的对话"),
            messages = (0 until msgs.length()).mapNotNull { j ->
                val m = msgs.optJSONObject(j) ?: return@mapNotNull null
                XiaojiMessage(m.optLong("id", 0L), m.optBoolean("fromUser"), m.optString("text"), m.optString("thinking"), m.optBoolean("failed"), m.optString("context"))
            },
            traces = (0 until trs.length()).mapNotNull { j ->
                val t = trs.optJSONObject(j) ?: return@mapNotNull null
                XiaojiTrace(t.optLong("id", 0L), t.optString("title"), runCatching { TraceStatus.valueOf(t.optString("status", "OK")) }.getOrDefault(TraceStatus.OK), t.optString("detail"), t.optInt("retries", 0), t.optInt("maxRetries", 5), t.optLong("costMs", 0L))
            }
        )
    }
}.getOrDefault(emptyList())

private fun serializeSessions(sessions: List<XiaojiSession>): String {
    val arr = JSONArray()
    sessions.forEach { s ->
        val o = JSONObject().apply {
            put("id", s.id)
            put("title", s.title)
            put("messages", JSONArray().apply { s.messages.forEach { m -> put(JSONObject().put("id", m.id).put("fromUser", m.fromUser).put("text", m.text).put("thinking", m.thinking).put("failed", m.failed).put("context", m.context)) } })
            put("traces", JSONArray().apply { s.traces.forEach { t -> put(JSONObject().put("id", t.id).put("title", t.title).put("status", t.status.name).put("detail", t.detail).put("retries", t.retries).put("maxRetries", t.maxRetries).put("costMs", t.costMs)) } })
        }
        arr.put(o)
    }
    return arr.toString()
}

/** 会话中的一条消息 */
private data class XiaojiMessage(
    val id: Long,
    val fromUser: Boolean,
    val text: String,
    val thinking: String = "",
    val failed: Boolean = false,
    /** 附件内容：界面只显示文件名，请求时随消息一起发送。 */
    val context: String = ""
)

/** 输入框里的附件：界面显示文件名，发送时带上内容。 */
private data class XiaojiAttachment(
    val id: Long,
    val name: String,
    val uri: android.net.Uri,
    val size: Long,
    val content: String = ""
)

/** 轨迹条目：一次请求 / 工具调用 / 重试记录 */
private data class XiaojiTrace(
    val id: Long,
    val title: String,
    val status: TraceStatus,
    val detail: String = "",
    val retries: Int = 0,
    val maxRetries: Int = 5,
    val costMs: Long = 0L
)

private enum class TraceStatus(val label: String) {
    RUNNING("探索中"), OK("成功"), FAILED("失败"), RETRIED("已重试")
}

/**
 * 小记 AI 助手页面。
 * [onBack] 返回上一页。
 */
@Composable
fun XiaojiAiPage(
    onBack: () -> Unit,
    initialText: String = "",
    requestKey: Int = 0,
    onInitialTextConsumed: () -> Unit = {},
    onSendToEditor: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val prefsStore = remember { PrefsStore.get(context) }
    val aiPrefs by prefsStore.prefs.collectAsState()
    val store = remember { context.getSharedPreferences("xiaoji_ai_sessions", Context.MODE_PRIVATE) }
    val initialSessions = remember(store) { loadSessions(store) }
    val sessions = remember { mutableStateListOf<XiaojiSession>().apply { addAll(initialSessions) } }
    var activeSessionId by remember { mutableLongStateOf(initialSessions.firstOrNull()?.id ?: 0L) }
    var tab by remember { mutableIntStateOf(0) }
    var title by remember { mutableStateOf(initialSessions.firstOrNull()?.title ?: "新的对话") }
    var renaming by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var configOpen by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf(TextFieldValue("")) }
    var generating by remember { mutableStateOf(false) }
    var activeJob by remember { mutableStateOf<Job?>(null) }
    var generation by remember { mutableLongStateOf(0L) }
    var nextId by remember {
        mutableLongStateOf((initialSessions.maxOfOrNull { session ->
            maxOf(session.id, session.messages.maxOfOrNull { it.id } ?: 0L,
                session.traces.maxOfOrNull { it.id } ?: 0L)
        } ?: 0L) + 1L)
    }
    var tokenPrompt by remember { mutableIntStateOf(0) }
    var tokenOutput by remember { mutableIntStateOf(0) }
    var tokenCache by remember { mutableIntStateOf(0) }
    var elapsedSec by remember { mutableIntStateOf(0) }
    LaunchedEffect(generating) {
        if (!generating) { elapsedSec = 0; return@LaunchedEffect }
        val start = android.os.SystemClock.elapsedRealtime()
        while (true) {
            elapsedSec = ((android.os.SystemClock.elapsedRealtime() - start) / 1000L).toInt()
            kotlinx.coroutines.delay(1000L)
        }
    }
    val messages = remember { mutableStateListOf<XiaojiMessage>().apply { addAll(initialSessions.firstOrNull()?.messages.orEmpty()) } }
    val traces = remember { mutableStateListOf<XiaojiTrace>().apply {
        addAll(initialSessions.firstOrNull()?.traces.orEmpty().map {
            if (it.status == TraceStatus.RUNNING) it.copy(status = TraceStatus.FAILED, detail = "上次请求已中断") else it
        })
    } }
    val expandedTraces = remember { mutableStateListOf<Long>() }
    val attachments = remember { mutableStateListOf<XiaojiAttachment>() }
    val availableModels = remember { mutableStateListOf<String>() }
    var modelsLoading by remember { mutableStateOf(false) }
    var statusPanel by remember { mutableStateOf<String?>(null) }
    fun saveSessions() {
        store.edit().putLong("active_session", activeSessionId)
            .putString("sessions", serializeSessions(sessions)).apply()
    }
    fun syncCurrentSession() {
        if (activeSessionId == 0L) return
        val session = XiaojiSession(activeSessionId, title, messages.toList(), traces.toList())
        val idx = sessions.indexOfFirst { it.id == activeSessionId }
        if (idx >= 0) sessions[idx] = session else sessions.add(0, session)
        saveSessions()
    }
    fun recountTokens() {
        tokenPrompt = messages.filter { it.fromUser }.sumOf { estimateTokens(it.text) }
        tokenOutput = messages.filter { !it.fromUser }.sumOf { estimateTokens(it.text) }
    }
    fun stopGeneration() {
        generation++ // Invalidate queued deltas before switching/clearing any state.
        activeJob?.cancel()
        activeJob = null
        generating = false
        traces.indices.forEach { i ->
            if (traces[i].status == TraceStatus.RUNNING) {
                traces[i] = traces[i].copy(status = TraceStatus.FAILED, detail = "生成已中断")
            }
        }
        recountTokens()
        syncCurrentSession()
    }
    fun startNewSession() {
        stopGeneration()
        activeSessionId = nextId++
        title = "新的对话"
        draft = TextFieldValue("")
        messages.clear(); traces.clear(); expandedTraces.clear(); attachments.clear()
        tokenCache = 0
        recountTokens()
        syncCurrentSession()
    }
    fun selectSession(session: XiaojiSession) {
        stopGeneration()
        // stopGeneration may have updated the selected active session.
        val selected = sessions.firstOrNull { it.id == session.id } ?: return
        activeSessionId = selected.id
        title = selected.title
        draft = TextFieldValue("")
        messages.clear(); messages.addAll(selected.messages)
        traces.clear(); traces.addAll(selected.traces)
        expandedTraces.clear(); attachments.clear()
        tokenCache = estimateTokens(messages.joinToString("\n") { it.text + it.context })
        recountTokens()
        saveSessions()
    }
    fun deleteSession(id: Long) {
        if (activeSessionId == id) stopGeneration()
        sessions.removeAll { it.id == id }
        if (activeSessionId == id) {
            activeSessionId = 0L // Do not resurrect the deleted session in stopGeneration.
            messages.clear(); traces.clear()
            val next = sessions.firstOrNull()
            if (next != null) selectSession(next) else startNewSession()
        }
        saveSessions()
    }
    LaunchedEffect(Unit) {
        val restored = sessions.firstOrNull { it.id == store.getLong("active_session", activeSessionId) }
        if (sessions.isEmpty()) startNewSession() else selectSession(restored ?: sessions.first())
    }
    LaunchedEffect(initialText, requestKey) {
        if (initialText.isNotBlank()) {
            startNewSession()
            title = initialText.take(12)
            draft = TextFieldValue(initialText)
            traces.add(XiaojiTrace(nextId++, "从编辑器导入选区", TraceStatus.OK,
                "已填入 ${initialText.length} 个字符，点击发送后请求模型"))
            syncCurrentSession()
            onInitialTextConsumed()
        }
    }
    fun addTrace(title: String, status: TraceStatus, detail: String = "", retries: Int = 0, cost: Long = 0L) {
        traces.add(0, XiaojiTrace(nextId++, title, status, detail, retries, costMs = cost))
    }
    val scope = rememberCoroutineScope()

    // 附件：选择文件后只保存为附件条目，输入框保持干净；发送时再读取内容。
    val attachmentLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val name = runCatching {
                context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
            }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "附件"
            val size = runCatching {
                context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.SIZE), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getLong(0) else 0L
                }
            }.getOrNull() ?: 0L
            val id = nextId++
            attachments.add(XiaojiAttachment(id = id, name = name, uri = uri, size = size))
            scope.launch {
                val content = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
                            val sb = StringBuilder()
                            val buf = CharArray(8192)
                            while (sb.length < 200_000) {
                                val n = reader.read(buf)
                                if (n <= 0) break
                                sb.append(buf, 0, minOf(n, 200_000 - sb.length))
                            }
                            sb.toString()
                        }
                    }.getOrNull()
                }
                val idx = attachments.indexOfFirst { it.id == id }
                if (idx >= 0) {
                    if (content.isNullOrEmpty()) {
                        attachments.removeAt(idx)
                        Toast.makeText(context, "无法读取附件或不是文本文件", Toast.LENGTH_SHORT).show()
                    } else {
                        attachments[idx] = attachments[idx].copy(content = content)
                    }
                }
            }
        }
    }

    fun refreshModels(auto: Boolean = false) {
        if (modelsLoading) return
        val p = prefsStore.prefs.value
        if (p.aiApiKey.isBlank() || p.aiBaseUrl.isBlank()) {
            if (!auto) Toast.makeText(context, "请先在模型参数中填写接口地址和 API Key", Toast.LENGTH_SHORT).show()
            return
        }
        modelsLoading = true
        scope.launch {
            val list = withContext(Dispatchers.IO) { fetchModels(p.aiBaseUrl, p.aiApiKey) }
            availableModels.clear()
            availableModels.addAll(list)
            modelsLoading = false
            if (list.isEmpty() && !auto) Toast.makeText(context, "获取模型列表失败，请检查接口地址和 API Key", Toast.LENGTH_SHORT).show()
        }
    }
    // Flush any last streamed fragment when navigating away or rotating the activity.
    val flushOnDispose by rememberUpdatedState({ stopGeneration() })
    DisposableEffect(Unit) { onDispose { flushOnDispose() } }

    fun send(overrideText: String? = null) {
        val text = (overrideText ?: draft.text).trim()
        if ((text.isEmpty() && attachments.isEmpty()) || generating) return
        val prefs = prefsStore.prefs.value
        if (prefs.aiApiKey.isBlank() || prefs.aiBaseUrl.isBlank()) {
            Toast.makeText(context, "请先在模型参数中填写 API Key", Toast.LENGTH_SHORT).show()
            configOpen = true
            return
        }
        tokenCache = estimateTokens(messages.joinToString("\n") { it.text + it.context })
        val attachmentContext = attachments.joinToString("\n\n") { a -> "【附件 ${a.name}】\n${a.content}" }
        messages.add(XiaojiMessage(nextId++, true, text, context = attachmentContext))
        if (title == "新的对话") title = text.take(12).ifBlank { attachments.firstOrNull()?.name ?: "附件对话" }
        attachments.clear()
        draft = TextFieldValue("")
        val requestMessages = messages.filter { (it.text.isNotBlank() || it.context.isNotBlank()) && !it.failed }.toList()
        val base = prefs.aiBaseUrl.trim().trimEnd('/')
        val model = prefs.aiModel.ifBlank { "gpt-4o-mini" }
        val started = System.currentTimeMillis()
        val sessionId = activeSessionId
        val requestGeneration = ++generation
        fun isCurrent() = sessionId == activeSessionId && requestGeneration == generation
        generating = true
        val traceId = nextId++
        traces.add(0, XiaojiTrace(traceId, "请求模型 · $model", TraceStatus.RUNNING,
            "POST $base/chat/completions", maxRetries = prefs.aiMaxRetries.coerceIn(0, 5)))
        val assistantId = nextId++
        messages.add(XiaojiMessage(assistantId, false, ""))
        recountTokens()
        syncCurrentSession()
        activeJob = scope.launch {
            var lastError = "请求失败"
            var accumulated = ""
            var lastSave = android.os.SystemClock.elapsedRealtime()
            val maxRetries = prefs.aiMaxRetries.coerceIn(0, 5)
            try {
                for (attempt in 0..maxRetries) {
                    val body = JSONObject().apply {
                        put("model", model); put("stream", true)
                        put("temperature", prefs.aiTemperature.toDouble())
                        put("max_tokens", prefs.aiMaxTokens)
                        put("messages", JSONArray().apply {
                            requestMessages.forEach { message ->
                                put(JSONObject().put("role", if (message.fromUser) "user" else "assistant")
                                    .put("content", (message.text + (if (message.context.isBlank()) "" else "\n\n" + message.context)).trim()))
                            }
                        })
                    }
                    val result = requestChat(base, prefs.aiApiKey, body) { delta ->
                        withContext(Dispatchers.Main.immediate) {
                            if (isCurrent()) {
                                accumulated += delta
                                val idx = messages.indexOfFirst { it.id == assistantId }
                                if (idx >= 0) messages[idx] = messages[idx].copy(text = accumulated)
                                val now = android.os.SystemClock.elapsedRealtime()
                                if (now - lastSave >= 500L) { syncCurrentSession(); lastSave = now }
                            }
                        }
                    }
                    if (!isCurrent()) return@launch
                    if (result.ok) {
                        val idx = traces.indexOfFirst { it.id == traceId }
                        if (idx >= 0) traces[idx] = traces[idx].copy(status = TraceStatus.OK,
                            detail = "回复完成，共 ${accumulated.length} 字符", retries = attempt,
                            costMs = System.currentTimeMillis() - started)
                        return@launch
                    }
                    lastError = result.error
                    // Never replay a partially received completion: it would duplicate output.
                    if (accumulated.isNotEmpty() || attempt == maxRetries) break
                    addTrace("已重试模型请求 (${attempt + 1}/$maxRetries)", TraceStatus.RETRIED, lastError, attempt + 1)
                    kotlinx.coroutines.delay(800L * (attempt + 1))
                }
                val idx = messages.indexOfFirst { it.id == assistantId }
                if (idx >= 0) messages[idx] = messages[idx].copy(
                    text = accumulated.ifBlank { "请求失败：$lastError" }, failed = true)
                val traceIdx = traces.indexOfFirst { it.id == traceId }
                if (traceIdx >= 0) traces[traceIdx] = traces[traceIdx].copy(status = TraceStatus.FAILED, detail = lastError)
            } catch (e: CancellationException) {
                throw e
            } finally {
                if (isCurrent()) {
                    generating = false
                    activeJob = null
                    recountTokens()
                    syncCurrentSession()
                }
            }
        }
    }

    Column(Modifier.fillMaxSize().pageBackground().navigationBarsPadding().imePadding()) {
        // ---- 顶部标题栏 ----
        Column(Modifier.fillMaxWidth().topBarBackground().statusBarsPadding()) {
            Row(
                Modifier.fillMaxWidth().height(Mt.BarHeight).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack, modifier = Modifier.size(46.dp)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", tint = SunColors.OnTopBar, modifier = Modifier.size(21.dp))
                }
                Column(
                    Modifier.weight(1f).clickable { renaming = true }
                ) {
                    Text(title, color = SunColors.OnTopBar, fontSize = 15.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${messages.size} 条消息 · ${traces.size} 步",
                        color = SunColors.OnTopBarMuted, fontSize = 9.5.sp, maxLines = 1
                    )
                }
                IconButton(onClick = { startNewSession() }, modifier = Modifier.size(42.dp)) {
                    Icon(Icons.Outlined.Add, "新建对话", tint = SunColors.OnTopBar, modifier = Modifier.size(20.dp))
                }
                Box {
                    IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(42.dp)) {
                        Icon(Icons.Default.MoreVert, "会话操作", tint = SunColors.OnTopBar, modifier = Modifier.size(20.dp))
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(text = { Text("模型参数") }, onClick = {
                            menuOpen = false
                            configOpen = true
                        })
                        DropdownMenuItem(text = { Text("导出对话") }, onClick = {
                            menuOpen = false
                            copyToClipboard(clipboard, messages.joinToString("\n\n") { (if (it.fromUser) "我: " else "AI: ") + it.text })
                            Toast.makeText(context, "对话已复制", Toast.LENGTH_SHORT).show()
                        })
                        DropdownMenuItem(text = { Text("清空会话") }, onClick = {
                            menuOpen = false
                            stopGeneration()
                            messages.clear(); traces.clear(); tokenPrompt = 0; tokenOutput = 0; tokenCache = 0
                            syncCurrentSession()
                        })
                        DropdownMenuItem(text = { Text("删除会话") }, onClick = {
                            menuOpen = false
                            deleteSession(activeSessionId)
                        })
                        DropdownMenuItem(text = { Text("导出全部轨迹日志") }, onClick = {
                            menuOpen = false
                            copyToClipboard(clipboard, traces.joinToString("\n") { "${it.title} · ${it.status.label} · ${it.detail}" })
                            Toast.makeText(context, "轨迹已复制", Toast.LENGTH_SHORT).show()
                        })
                    }
                }
            }
            // ---- 标签栏 ----
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
                TabChip("对话", tab == 0) { tab = 0 }
                Spacer(Modifier.width(8.dp))
                TabChip("轨迹", tab == 1) { tab = 1 }
                Spacer(Modifier.width(8.dp))
                var historyOpen by remember { mutableStateOf(false) }
                Box {
                    Text("历史", color = SunColors.TextSecondary, fontSize = 11.5.sp, modifier = Modifier.clip(RoundedCornerShape(9.dp)).clickable { historyOpen = true }.padding(horizontal = 10.dp, vertical = 5.dp))
                    DropdownMenu(expanded = historyOpen, onDismissRequest = { historyOpen = false }) {
                        sessions.forEach { session ->
                            DropdownMenuItem(text = { Text(session.title.ifBlank { "新的对话" }) }, onClick = { selectSession(session); historyOpen = false })
                            DropdownMenuItem(text = { Text("删除：${session.title.ifBlank { "新的对话" }}") }, onClick = { deleteSession(session.id); historyOpen = false })
                        }
                    }
                }
            }
        }

        // ---- 中间内容 ----
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (tab == 0) {
                val listState = rememberLazyListState()
                LaunchedEffect(messages.size, messages.lastOrNull()?.text, generating) {
                    if (messages.isNotEmpty()) {
                        val target = (messages.lastIndex + if (generating) 1 else 0)
                        // 流式输出时直接跟到底，避免每个 token 都启动一次滚动动画。
                        runCatching { if (generating) listState.scrollToItem(target) else listState.animateScrollToItem(target) }
                    }
                }
                if (messages.isEmpty()) {
                    Column(
                        Modifier.fillMaxSize().padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text("小记 AI 助手", color = SunColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "可以问我代码问题、让它读文件或排错。",
                            color = SunColors.TextTertiary, fontSize = 11.5.sp, lineHeight = 17.sp
                        )
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(messages, key = { it.id }) { msg ->
                            MessageBubble(
                                msg = msg,
                                onCopy = { copyToClipboard(clipboard, msg.text); Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show() },
                                onDelete = { stopGeneration(); messages.removeAll { it.id == msg.id }; recountTokens(); syncCurrentSession() },
                                onRegenerate = {
                                    val lastUser = messages.lastOrNull { it.fromUser }?.text
                                    if (lastUser != null) {
                                        addTrace("重新生成 · ${lastUser.take(16)}", TraceStatus.OK, "重新请求模型")
                                        send(lastUser)
                                    }
                                },
                                onSendToEditor = { onSendToEditor(msg.text) }
                            )
                        }
                        val activeTrace = traces.firstOrNull { it.status == TraceStatus.RUNNING || it.status == TraceStatus.RETRIED }
                        if (activeTrace != null) {
                            item(key = "tool-${activeTrace.id}") {
                                ToolCallCard(
                                    trace = activeTrace,
                                    expanded = activeTrace.id in expandedTraces,
                                    onToggle = {
                                        if (activeTrace.id in expandedTraces) expandedTraces.remove(activeTrace.id)
                                        else expandedTraces.add(activeTrace.id)
                                    }
                                )
                            }
                        }
                        if (generating) {
                            item(key = "xiaoji-generating") {
                                Row(
                                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    BirdLoader(Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        "小记深入探索中，用时 ${formatElapsed(elapsedSec)}",
                                        color = SunColors.Accent, fontSize = 10.5.sp
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (traces.isEmpty()) {
                        item {
                            Text("还没有轨迹记录", color = SunColors.TextTertiary, fontSize = 11.5.sp, modifier = Modifier.padding(12.dp))
                        }
                    }
                    items(traces, key = { it.id }) { trace ->
                        TraceRow(
                            trace = trace,
                            expanded = trace.id in expandedTraces,
                            onToggle = { if (trace.id in expandedTraces) expandedTraces.remove(trace.id) else expandedTraces.add(trace.id) },
                            onCopy = { copyToClipboard(clipboard, "${trace.title}\n${trace.status.label}\n${trace.detail}") }
                        )
                    }
                }
            }
        }

        // ---- 底部状态栏 / 工作区信息 ----
        val totalTokens = tokenPrompt + tokenOutput
        Column(Modifier.fillMaxWidth().background(SunColors.Surface1)) {
            if (statusPanel != null) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                    Text("工作区", color = SunColors.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(4.dp))
                    StatRow("轮次", "${messages.count { it.fromUser }}")
                    StatRow("步骤", "${traces.size}")
                    StatRow("总 token", "$totalTokens")
                    StatRow("缓存上下文", "$tokenCache token")
                    StatRow("输入", "$tokenPrompt token")
                    StatRow("输出", "$tokenOutput token")
                    StatRow("会话", "${sessions.size} 个 · 当前 ${title.ifBlank { "新的对话" }}")
                }
            }
            Row(
                Modifier.fillMaxWidth().clickable { statusPanel = if (statusPanel == null) "workspace" else null }
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("轮次 ${messages.count { it.fromUser }} · 步骤 ${traces.size}", color = SunColors.TextTertiary, fontSize = 9.sp)
                Spacer(Modifier.width(8.dp))
                Text(if (statusPanel == null) "查看 ▴" else "收起 ▾", color = SunColors.Accent, fontSize = 9.sp)
                Spacer(Modifier.weight(1f))
                Text(
                    "缓存 $tokenCache · 总 $totalTokens",
                    color = SunColors.TextTertiary, fontSize = 9.sp, fontFamily = FontFamily.Monospace
                )
            }
        }

        // ---- 底部输入区 ----
        Column(Modifier.fillMaxWidth().background(SunColors.Surface2).padding(horizontal = 8.dp, vertical = 6.dp)) {
            Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                var modelMenu by remember { mutableStateOf(false) }
                Box {
                    Text(
                        (if (modelsLoading) "获取模型中… " else "") + "模型 · ${aiPrefs.aiModel}",
                        color = SunColors.Accent, fontSize = 10.sp,
                        modifier = Modifier.clip(RoundedCornerShape(9.dp)).background(SunColors.AccentSoft)
                            .clickable { modelMenu = true; if (availableModels.isEmpty()) refreshModels(auto = true) }
                            .padding(horizontal = 9.dp, vertical = 4.dp)
                    )
                    DropdownMenu(expanded = modelMenu, onDismissRequest = { modelMenu = false }) {
                        availableModels.forEach { name ->
                            DropdownMenuItem(text = { Text(name) }, onClick = {
                                prefsStore.update { it.copy(aiModel = name) }
                                modelMenu = false
                            })
                        }
                        DropdownMenuItem(text = { Text("手动填写 / 接口参数…") }, onClick = {
                            modelMenu = false
                            configOpen = true
                        })
                    }
                }
                Spacer(Modifier.weight(1f))
                Text(
                    if (aiPrefs.aiApiKey.isBlank()) "未配置接口" else "已连接配置",
                    color = if (aiPrefs.aiApiKey.isBlank()) SunColors.Warning else SunColors.TextTertiary,
                    fontSize = 9.sp
                )
            }
            if (attachments.isNotEmpty()) {
                LazyRow(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(attachments, key = { it.id }) { a ->
                        Row(
                            Modifier.clip(RoundedCornerShape(9.dp)).background(SunColors.Surface3).padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("📎 ${a.name}", color = SunColors.TextSecondary, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Spacer(Modifier.width(6.dp))
                            Text("×", color = SunColors.TextTertiary, fontSize = 12.sp,
                                modifier = Modifier.clickable { attachments.removeAll { it.id == a.id } })
                        }
                    }
                }
            }
            Row(verticalAlignment = Alignment.Bottom) {
                IconButton(onClick = { attachmentLauncher.launch(arrayOf("text/*", "application/json", "application/xml", "application/octet-stream")) }, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Outlined.Add, "添加附件", tint = SunColors.TextSecondary, modifier = Modifier.size(20.dp))
                }
                Box(
                    Modifier.weight(1f)
                        .heightIn(min = 38.dp, max = 132.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(SunColors.Surface3)
                        .padding(horizontal = 12.dp, vertical = 9.dp)
                ) {
                    if (draft.text.isEmpty()) {
                        Text("发消息给小记…（支持粘贴代码）", color = SunColors.TextTertiary, fontSize = 12.5.sp)
                    }
                    BasicTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        textStyle = androidx.compose.ui.text.TextStyle(color = SunColors.TextPrimary, fontSize = 12.5.sp, lineHeight = 18.sp),
                        cursorBrush = androidx.compose.ui.graphics.SolidColor(SunColors.Accent),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Spacer(Modifier.width(6.dp))
                Box(
                    Modifier.size(36.dp).clip(CircleShape)
                        .background(if (generating) SunColors.Danger else SunColors.Accent)
                        .clickable {
                            if (generating) {
                                stopGeneration()
                                addTrace("已停止生成", TraceStatus.OK, "用户中断请求")
                                syncCurrentSession()
                            } else send()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        if (generating) Icons.Default.Stop else Icons.AutoMirrored.Filled.Send,
                        if (generating) "停止" else "发送",
                        tint = Color.White,
                        modifier = Modifier.size(17.dp)
                    )
                }
            }
            LazyRow(
                Modifier.fillMaxWidth().padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(QUICK_PROMPTS) { prompt ->
                    Text(
                        prompt,
                        color = SunColors.Accent,
                        fontSize = 10.5.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(SunColors.AccentSoft)
                            .clickable { draft = TextFieldValue(prompt) }
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }
        }
    }

    if (renaming) {
        InputDialog(
            title = "重命名会话",
            label = "标题",
            initial = title,
            confirmText = "保存",
            onDismiss = { renaming = false },
            onConfirm = { name ->
                if (name.isNotBlank()) { title = name; syncCurrentSession() }
                renaming = false
            }
        )
    }

    if (configOpen) {
        AiConfigDialog(onDismiss = { configOpen = false })
    }
}

@Composable
private fun AiConfigDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val prefsStore = remember { PrefsStore.get(context) }
    val prefs by prefsStore.prefs.collectAsState()
    var baseUrl by remember { mutableStateOf(prefs.aiBaseUrl) }
    var apiKey by remember { mutableStateOf(prefs.aiApiKey) }
    var model by remember { mutableStateOf(prefs.aiModel) }
    var temperature by remember { mutableStateOf(prefs.aiTemperature.toString()) }
    var maxTokens by remember { mutableStateOf(prefs.aiMaxTokens.toString()) }
    var maxRetries by remember { mutableStateOf(prefs.aiMaxRetries.toString()) }
    var models by remember { mutableStateOf<List<String>>(emptyList()) }
    var modelsLoading by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun refreshModels() {
        if (modelsLoading) return
        modelsLoading = true
        scope.launch {
            models = withContext(Dispatchers.IO) { fetchModels(baseUrl, apiKey) }
            modelsLoading = false
            if (models.isEmpty()) Toast.makeText(context, "获取模型列表失败，请检查接口地址和 API Key", Toast.LENGTH_SHORT).show()
        }
    }
    LaunchedEffect(Unit) { refreshModels() }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("小记 AI 模型参数", color = SunColors.TextPrimary, fontSize = 16.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ConfigField("接口地址", baseUrl) { baseUrl = it }
                ConfigField("API Key", apiKey) { apiKey = it }
                ConfigField("模型", model) { model = it }
                androidx.compose.material3.TextButton(
                    onClick = { refreshModels() },
                    enabled = !modelsLoading
                ) { Text(if (modelsLoading) "获取中…" else "获取模型列表", fontSize = 10.sp, color = SunColors.Accent) }
                if (models.isNotEmpty()) {
                    Text("选择模型列表", color = SunColors.TextTertiary, fontSize = 10.sp)
                    androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(models) { item ->
                            Text(item, color = if (item == model) SunColors.Accent else SunColors.TextSecondary, fontSize = 10.sp, modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(SunColors.Surface2).clickable { model = item }.padding(horizontal = 8.dp, vertical = 5.dp))
                        }
                    }
                }
                ConfigField("温度", temperature) { temperature = it }
                ConfigField("最大输出长度", maxTokens) { maxTokens = it }
                ConfigField("最大重试次数 (0-5)", maxRetries) { maxRetries = it }
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = {
                prefsStore.update {
                    it.copy(
                        aiBaseUrl = baseUrl.trim().ifBlank { "https://api.openai.com/v1" },
                        aiApiKey = apiKey.trim(),
                        aiModel = model.trim().ifBlank { "gpt-4o-mini" },
                        aiTemperature = temperature.toFloatOrNull()?.coerceIn(0f, 2f) ?: it.aiTemperature,
                        aiMaxTokens = maxTokens.toIntOrNull()?.coerceIn(128, 32768) ?: it.aiMaxTokens,
                        aiMaxRetries = maxRetries.toIntOrNull()?.coerceIn(0, 5) ?: it.aiMaxRetries
                    )
                }
                onDismiss()
            }) { Text("保存", color = SunColors.Accent, fontSize = 13.sp) }
        },
        dismissButton = {
            androidx.compose.material3.TextButton(onClick = onDismiss) { Text("取消", color = SunColors.TextSecondary, fontSize = 13.sp) }
        }
    )
}

@Composable
private fun ConfigField(label: String, value: String, onChange: (String) -> Unit) {
    Column {
        Text(label, color = SunColors.TextTertiary, fontSize = 10.sp)
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            textStyle = androidx.compose.ui.text.TextStyle(color = SunColors.TextPrimary, fontSize = 12.sp),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(SunColors.Accent),
            modifier = Modifier.fillMaxWidth().padding(top = 3.dp).clip(RoundedCornerShape(8.dp)).background(SunColors.Surface2).padding(horizontal = 8.dp, vertical = 6.dp)
        )
    }
}

private val QUICK_PROMPTS = listOf(
    "/排错", "/解释代码", "/逆向分析", "/Smali 解析", "/优化性能"
)

@Composable
private fun StatRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 1.dp)) {
        Text(label, color = SunColors.TextTertiary, fontSize = 10.sp)
        Spacer(Modifier.weight(1f))
        Text(value, color = SunColors.TextSecondary, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun TabChip(label: String, active: Boolean, onClick: () -> Unit) {
    Text(
        label,
        color = if (active) SunColors.Accent else SunColors.TextSecondary,
        fontSize = 11.5.sp,
        fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
        modifier = Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(if (active) SunColors.AccentSoft else Color.Transparent)
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 5.dp)
    )
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun MessageBubble(
    msg: XiaojiMessage,
    onCopy: () -> Unit,
    onDelete: () -> Unit,
    onRegenerate: () -> Unit,
    onSendToEditor: () -> Unit
) {
    var showThinking by remember { mutableStateOf(false) }
    var hoverCopy by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (msg.fromUser) Arrangement.End else Arrangement.Start) {
        Column(
            Modifier
                .fillMaxWidth(0.86f)
                .clip(RoundedCornerShape(14.dp))
                .background(if (msg.fromUser) SunColors.AccentSoft else SunColors.Surface3)
                .combinedClickable(
                    onClick = { if (msg.thinking.isNotEmpty()) showThinking = !showThinking },
                    onLongClick = { hoverCopy = true }
                )
                .padding(12.dp)
        ) {
            if (msg.text.isBlank() && !msg.failed) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    BirdLoader(Modifier.size(16.dp))
                    Text("小记深入探索中…", color = SunColors.TextTertiary, fontSize = 10.5.sp)
                }
            }
            if (msg.thinking.isNotEmpty()) {
                Text(
                    if (showThinking) "收起思考" else "展开思考",
                    color = SunColors.TextTertiary, fontSize = 9.5.sp
                )
                if (showThinking) {
                    Spacer(Modifier.height(4.dp))
                    Text(msg.thinking, color = SunColors.TextTertiary, fontSize = 10.5.sp, lineHeight = 15.sp)
                    Spacer(Modifier.height(6.dp))
                }
            }
            if (msg.failed) {
                Text(
                    msg.text,
                    color = SunColors.Danger,
                    fontSize = 12.5.sp,
                    lineHeight = 19.sp
                )
            } else {
                MarkdownMessage(msg.text)
            }
            if (msg.context.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text("📎 已附带附件内容", color = SunColors.TextTertiary, fontSize = 9.5.sp)
            }
        }
    }
    DropdownMenu(expanded = hoverCopy, onDismissRequest = { hoverCopy = false }) {
        DropdownMenuItem(text = { Text("复制") }, onClick = { hoverCopy = false; onCopy() })
        DropdownMenuItem(text = { Text("重新生成") }, onClick = { hoverCopy = false; onRegenerate() })
        DropdownMenuItem(text = { Text("发送到编辑器") }, onClick = { hoverCopy = false; onSendToEditor() })
        DropdownMenuItem(text = { Text("删除本条") }, onClick = { hoverCopy = false; onDelete() })
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun TraceRow(
    trace: XiaojiTrace,
    expanded: Boolean,
    onToggle: () -> Unit,
    onCopy: () -> Unit
) {
    val color = when (trace.status) {
        TraceStatus.FAILED -> SunColors.Danger
        TraceStatus.RUNNING -> SunColors.Accent
        else -> SunColors.TextSecondary
    }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(SunColors.Surface2)
            .combinedClickable(onClick = onToggle, onLongClick = onCopy)
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (trace.status == TraceStatus.RUNNING) BirdLoader(Modifier.size(11.dp))
            else Text("›", color = color, fontSize = 12.sp)
            Spacer(Modifier.width(6.dp))
            Text(
                trace.title,
                color = SunColors.TextPrimary, fontSize = 11.5.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
            )
            if (trace.retries > 0) {
                Text("已重试 (${trace.retries}/${trace.maxRetries})", color = SunColors.Warning, fontSize = 9.sp)
                Spacer(Modifier.width(6.dp))
            }
            if (trace.costMs > 0) Text("${trace.costMs}ms", color = SunColors.TextTertiary, fontSize = 9.sp)
        }
        if (expanded && trace.detail.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(trace.detail, color = SunColors.TextSecondary, fontSize = 10.sp, lineHeight = 15.sp, fontFamily = FontFamily.Monospace)
        }
    }
}

private sealed interface MdBlock {
    data class Prose(val text: String) : MdBlock
    data class Code(val lang: String, val code: String) : MdBlock
}

/** 轻量 Markdown：围栏代码块单独渲染，普通段落做行内样式。 */
private fun parseMarkdown(text: String): List<MdBlock> {
    val blocks = ArrayList<MdBlock>()
    val prose = StringBuilder()
    fun flush() {
        val body = prose.toString().trim('\n')
        if (body.isNotEmpty()) blocks.add(MdBlock.Prose(body))
        prose.setLength(0)
    }
    val lines = text.split('\n')
    var i = 0
    while (i < lines.size) {
        val trimmed = lines[i].trimStart()
        if (trimmed.startsWith("```")) {
            flush()
            val lang = trimmed.removePrefix("```").trim()
            val code = StringBuilder()
            i++
            while (i < lines.size && !lines[i].trimStart().startsWith("```")) {
                code.append(lines[i])
                if (i < lines.size - 1) code.append('\n')
                i++
            }
            if (i < lines.size) i++
            blocks.add(MdBlock.Code(lang.ifBlank { "code" }, code.toString()))
        } else {
            prose.append(lines[i]).append('\n')
            i++
        }
    }
    flush()
    return blocks
}

private fun inlineMarkdown(text: String): AnnotatedString = buildAnnotatedString {
    var i = 0
    while (i < text.length) {
        when {
            text.startsWith("**", i) -> {
                val end = text.indexOf("**", i + 2)
                if (end > i) {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(text.substring(i + 2, end)) }
                    i = end + 2
                } else {
                    append(text[i]); i++
                }
            }
            text[i] == '`' -> {
                val end = text.indexOf('`', i + 1)
                if (end > i) {
                    withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) {
                        append(text.substring(i + 1, end))
                    }
                    i = end + 1
                } else {
                    append(text[i]); i++
                }
            }
            else -> {
                append(text[i]); i++
            }
        }
    }
}

@Composable
private fun MarkdownMessage(text: String, modifier: Modifier = Modifier) {
    val blocks = remember(text) { parseMarkdown(text) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        blocks.forEach { block ->
            when (block) {
                is MdBlock.Prose -> Text(
                    inlineMarkdown(block.text),
                    color = SunColors.TextPrimary, fontSize = 12.5.sp, lineHeight = 19.sp
                )
                is MdBlock.Code -> CodeBlock(block.lang, block.code)
            }
        }
    }
}

@Composable
private fun CodeBlock(lang: String, code: String) {
    val context = LocalContext.current
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(SunColors.Surface2)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(lang, color = SunColors.TextTertiary, fontSize = 9.sp, modifier = Modifier.weight(1f))
            Text(
                "复制", color = SunColors.Accent, fontSize = 9.5.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable {
                        copyToClipboard(clipboard, code)
                        Toast.makeText(context, "代码已复制", Toast.LENGTH_SHORT).show()
                    }
                    .padding(horizontal = 6.dp, vertical = 3.dp)
            )
        }
        Text(
            code.trimEnd(),
            color = SunColors.TextPrimary, fontSize = 10.5.sp,
            fontFamily = FontFamily.Monospace, lineHeight = 15.sp,
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 6.dp)
        )
    }
}

@Composable
private fun ToolCallCard(trace: XiaojiTrace, expanded: Boolean, onToggle: () -> Unit) {
    val color = when (trace.status) {
        TraceStatus.FAILED -> SunColors.Danger
        TraceStatus.RUNNING -> SunColors.Accent
        else -> SunColors.TextSecondary
    }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(SunColors.Surface2)
            .clickable { onToggle() }
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (trace.status == TraceStatus.RUNNING) BirdLoader(Modifier.size(12.dp))
            else Text("›", color = color, fontSize = 12.sp)
            Spacer(Modifier.width(6.dp))
            Text("工具调用", color = SunColors.TextTertiary, fontSize = 9.sp)
            Spacer(Modifier.width(6.dp))
            Text(
                trace.title, color = SunColors.TextPrimary, fontSize = 11.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
            )
            Text(trace.status.label, color = color, fontSize = 9.sp)
        }
        if (expanded && trace.detail.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(
                trace.detail, color = SunColors.TextSecondary, fontSize = 10.sp,
                lineHeight = 15.sp, fontFamily = FontFamily.Monospace
            )
        }
    }
}

private fun formatElapsed(seconds: Int): String =
    if (seconds < 60) "${seconds} 秒"
    else "${seconds / 60} 分 ${seconds % 60} 秒"

/** 小记的标志：一只扇翅膀的小鸟。 */
@Composable
private fun BirdLoader(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "bird")
    val flap by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 420, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "wing"
    )
    // SunColors 是 @Composable 属性，只能在组合作用域取值，不能放进 Canvas 绘制 lambda。
    val color = SunColors.Accent
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val cx = w / 2f
        val cy = h * 0.56f
        val wingLift = h * (0.10f + 0.30f * flap)
        val stroke = (w * 0.08f).coerceAtLeast(1f)
        val left = Path().apply {
            moveTo(cx, cy)
            quadraticBezierTo(cx - w * 0.18f, cy - wingLift, cx - w * 0.42f, cy - wingLift * 0.15f)
            quadraticBezierTo(cx - w * 0.20f, cy + h * 0.08f, cx, cy + h * 0.04f)
        }
        val right = Path().apply {
            moveTo(cx, cy)
            quadraticBezierTo(cx + w * 0.18f, cy - wingLift, cx + w * 0.42f, cy - wingLift * 0.15f)
            quadraticBezierTo(cx + w * 0.20f, cy + h * 0.08f, cx, cy + h * 0.04f)
        }
        drawPath(left, color, style = Stroke(width = stroke))
        drawPath(right, color, style = Stroke(width = stroke))
        drawCircle(color, radius = w * 0.06f, center = Offset(cx, cy + h * 0.12f))
    }
}

private fun estimateTokens(text: String): Int = (text.length / 4).coerceAtLeast(1)

private fun copyToClipboard(clipboard: ClipboardManager, text: String) {
    runCatching { clipboard.setPrimaryClip(ClipData.newPlainText("xiaoji", text)) }
}

private data class ChatResult(val ok: Boolean, val fullText: String = "", val error: String = "")

/** OpenAI 兼容 /chat/completions 请求；支持 SSE 流式增量。 */
private suspend fun requestChat(
    baseUrl: String,
    apiKey: String,
    body: JSONObject,
    onDelta: suspend (String) -> Unit
): ChatResult = withContext(Dispatchers.IO) {
    val connRef = AtomicReference<HttpURLConnection?>(null)
    var disconnectOnCancel: DisposableHandle? = null
    try {
        val connection = (URL("$baseUrl/chat/completions").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20_000
            readTimeout = 120_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Authorization", "Bearer $apiKey")
        }
        connRef.set(connection)
        val requestJob = currentCoroutineContext().job
        disconnectOnCancel = requestJob.invokeOnCompletion { cause ->
            if (cause is CancellationException) runCatching { connRef.get()?.disconnect() }
        }
        requestJob.ensureActive()
        connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        val code = connection.responseCode
        if (code !in 200..299) {
            val err = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty().take(500)
            return@withContext ChatResult(false, error = "HTTP $code ${err.ifBlank { connection.responseMessage.orEmpty() }}")
        }
        val stream = connection.inputStream.bufferedReader(Charsets.UTF_8)
        val full = StringBuilder()
        var line: String?
        while (stream.readLine().also { line = it } != null) {
            currentCoroutineContext().ensureActive()
            val l = line!!.trim()
            if (!l.startsWith("data:")) continue
            val data = l.removePrefix("data:").trim()
            if (data == "[DONE]") break
            val obj = runCatching { JSONObject(data) }.getOrNull() ?: continue
            val choices = obj.optJSONArray("choices") ?: continue
            if (choices.length() == 0) continue
            val delta = choices.getJSONObject(0).optJSONObject("delta")
            val content = delta?.optString("content").orEmpty()
            if (content.isNotEmpty()) {
                full.append(content)
                onDelta(content)
            }
        }
        val usage = connection.getHeaderField("x-usage-cache")
        if (usage != null) { /* reserved */ }
        return@withContext ChatResult(true, full.toString())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        ChatResult(false, error = e.message ?: "网络异常")
    } finally {
        disconnectOnCancel?.dispose()
        runCatching { connRef.get()?.disconnect() }
    }
}

private suspend fun fetchModels(baseUrl: String, apiKey: String): List<String> = withContext(Dispatchers.IO) {
    var conn: HttpURLConnection? = null
    try {
        conn = (URL("${baseUrl.trimEnd('/')}/models").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 15_000
            setRequestProperty("Authorization", "Bearer ${apiKey.trim()}")
        }
        if (conn.responseCode !in 200..299) return@withContext emptyList()
        val text = conn.inputStream.bufferedReader().use { it.readText() }
        val arr = JSONObject(text).optJSONArray("data") ?: return@withContext emptyList()
        (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.optString("id") }.filter { it.isNotBlank() }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        emptyList()
    } finally {
        runCatching { conn?.disconnect() }
    }
}
