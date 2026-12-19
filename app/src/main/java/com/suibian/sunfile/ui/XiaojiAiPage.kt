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
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.foundation.layout.systemBarsPadding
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
import androidx.compose.material.icons.outlined.Cached
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Memory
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.ImageVector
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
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

/** 一个模型供应商条目：同一个接口下可以有多个模型，也可以有多个供应商。 */
internal data class AiProfile(
    val id: Long,
    val provider: String,
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    val temperature: Float = 0.7f,
    val maxTokens: Int = 2048,
    val maxRetries: Int = 3,
    val contextTokens: Int = 128000,
    val reasoning: String = "默认"
)

internal fun loadProfiles(sp: android.content.SharedPreferences): List<AiProfile> = runCatching {
    val arr = JSONArray(sp.getString("profiles", "[]") ?: "[]")
    (0 until arr.length()).mapNotNull { i ->
        val o = arr.optJSONObject(i) ?: return@mapNotNull null
        AiProfile(
            id = o.optLong("id", 0L),
            provider = o.optString("provider", "自定义供应商"),
            baseUrl = o.optString("baseUrl", ""),
            apiKey = o.optString("apiKey", ""),
            model = o.optString("model", ""),
            temperature = o.optDouble("temperature", 0.7).toFloat(),
            maxTokens = o.optInt("maxTokens", 2048),
            maxRetries = o.optInt("maxRetries", 3),
            contextTokens = o.optInt("contextTokens", 128000),
            reasoning = o.optString("reasoning", "默认")
        )
    }
}.getOrDefault(emptyList())

private fun serializeProfiles(profiles: List<AiProfile>): String {
    val arr = JSONArray()
    profiles.forEach { p ->
        arr.put(
            JSONObject()
                .put("id", p.id)
                .put("provider", p.provider)
                .put("baseUrl", p.baseUrl)
                .put("apiKey", p.apiKey)
                .put("model", p.model)
                .put("temperature", p.temperature.toDouble())
                .put("maxTokens", p.maxTokens)
                .put("maxRetries", p.maxRetries)
                .put("contextTokens", p.contextTokens)
                .put("reasoning", p.reasoning)
        )
    }
    return arr.toString()
}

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
    val profileStore = remember { context.getSharedPreferences("xiaoji_ai_profiles", Context.MODE_PRIVATE) }
    val initialSessions = remember(store) { loadSessions(store) }
    val sessions = remember { mutableStateListOf<XiaojiSession>().apply { addAll(initialSessions) } }
    var activeSessionId by remember { mutableLongStateOf(initialSessions.firstOrNull()?.id ?: 0L) }
    var tab by remember { mutableIntStateOf(0) }
    var title by remember { mutableStateOf(initialSessions.firstOrNull()?.title ?: "新的对话") }
    var renaming by remember { mutableStateOf(false) }
    var newChatConfirm by remember { mutableStateOf(false) }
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
    val profiles = remember { mutableStateListOf<AiProfile>().apply { addAll(loadProfiles(profileStore)) } }
    var activeProfileId by remember { mutableLongStateOf(profileStore.getLong("active", profiles.firstOrNull()?.id ?: 0L)) }
    var statusPanel by remember { mutableStateOf<String?>(null) }
    val modelCatalog = remember { mutableStateMapOf<Long, List<String>>() }
    var catalogLoading by remember { mutableStateOf(false) }
    var catalogError by remember { mutableStateOf("") }
    fun saveProfiles() {
        profileStore.edit()
            .putString("profiles", serializeProfiles(profiles))
            .putLong("active", activeProfileId)
            .apply()
    }
    fun currentProfile(): AiProfile = profiles.firstOrNull { it.id == activeProfileId }
        ?: profiles.firstOrNull()
        ?: AiProfile(0L, "默认供应商", aiPrefs.aiBaseUrl, aiPrefs.aiApiKey, aiPrefs.aiModel,
            aiPrefs.aiTemperature, aiPrefs.aiMaxTokens, aiPrefs.aiMaxRetries)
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
        if (profiles.isEmpty()) {
            val p = AiProfile(nextId++, "默认供应商", aiPrefs.aiBaseUrl, aiPrefs.aiApiKey, aiPrefs.aiModel,
                aiPrefs.aiTemperature, aiPrefs.aiMaxTokens, aiPrefs.aiMaxRetries)
            profiles.add(p)
            activeProfileId = p.id
            saveProfiles()
        } else if (profiles.none { it.id == activeProfileId }) {
            activeProfileId = profiles.first().id
            saveProfiles()
        }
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

    fun refreshCatalog() {
        if (catalogLoading) return
        catalogLoading = true
        catalogError = ""
        scope.launch {
            val errors = mutableListOf<String>()
            profiles.forEach { profile ->
                if (profile.baseUrl.isNotBlank()) {
                    val result = withContext(Dispatchers.IO) { fetchModels(profile.baseUrl, profile.apiKey) }
                    if (result.models.isNotEmpty()) modelCatalog[profile.id] = result.models
                    else errors.add("${profile.provider}：${result.error}")
                }
            }
            catalogError = errors.joinToString("\n")
            catalogLoading = false
            if (errors.isNotEmpty()) {
                Toast.makeText(context, "运行失败：${errors.first()}", Toast.LENGTH_SHORT).show()
            }
        }
    }
    LaunchedEffect(configOpen) {
        if (configOpen && modelCatalog.isEmpty() && !catalogLoading) refreshCatalog()
    }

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

    // Flush any last streamed fragment when navigating away or rotating the activity.
    val flushOnDispose by rememberUpdatedState({ stopGeneration() })
    DisposableEffect(Unit) { onDispose { flushOnDispose() } }

    fun send(overrideText: String? = null) {
        val text = (overrideText ?: draft.text).trim()
        if ((text.isEmpty() && attachments.isEmpty()) || generating) return
        val profile = currentProfile()
        if (profile.baseUrl.isBlank() || profile.model.isBlank()) {
            Toast.makeText(context, "请先在模型设置中配置接口地址和模型", Toast.LENGTH_SHORT).show()
            configOpen = true
            return
        }
        tokenCache = estimateTokens(messages.joinToString("\n") { it.text + it.context })
        val attachmentContext = attachments.joinToString("\n\n") { a -> "【附件 ${a.name}】\n${a.content}" }
        messages.add(XiaojiMessage(nextId++, true, text, context = attachmentContext))
        if (title == "新的对话") title = text.take(12).ifBlank { attachments.firstOrNull()?.name ?: "附件对话" }
        attachments.clear()
        draft = TextFieldValue("")
        var requestMessages = messages.filter { (it.text.isNotBlank() || it.context.isNotBlank()) && !it.failed }.toList()
        // 按配置的上下文上限裁剪最旧的消息，至少保留当前一条。
        val contextLimit = profile.contextTokens.coerceAtLeast(1024)
        while (requestMessages.size > 1 &&
            requestMessages.sumOf { estimateTokens(it.text + it.context) } > contextLimit
        ) {
            requestMessages = requestMessages.drop(1)
        }
        val base = profile.baseUrl.trim().trimEnd('/')
        val model = profile.model.ifBlank { "gpt-4o-mini" }
        val started = System.currentTimeMillis()
        val sessionId = activeSessionId
        val requestGeneration = ++generation
        fun isCurrent() = sessionId == activeSessionId && requestGeneration == generation
        generating = true
        val traceId = nextId++
        traces.add(0, XiaojiTrace(traceId, "请求模型 · $model", TraceStatus.RUNNING,
            "POST $base/chat/completions", maxRetries = profile.maxRetries.coerceIn(0, 5)))
        val assistantId = nextId++
        messages.add(XiaojiMessage(assistantId, false, ""))
        recountTokens()
        syncCurrentSession()
        activeJob = scope.launch {
            var lastError = "请求失败"
            var accumulated = ""
            var lastSave = android.os.SystemClock.elapsedRealtime()
            val maxRetries = profile.maxRetries.coerceIn(0, 5)
            try {
                for (attempt in 0..maxRetries) {
                    val body = JSONObject().apply {
                        put("model", model); put("stream", true)
                        put("temperature", profile.temperature.toDouble())
                        put("max_tokens", profile.maxTokens)
                        when (profile.reasoning) {
                            "低" -> put("reasoning_effort", "low")
                            "中" -> put("reasoning_effort", "medium")
                            "高" -> put("reasoning_effort", "high")
                        }
                        put("messages", JSONArray().apply {
                            requestMessages.forEach { message ->
                                put(JSONObject().put("role", if (message.fromUser) "user" else "assistant")
                                    .put("content", (message.text + (if (message.context.isBlank()) "" else "\n\n" + message.context)).trim()))
                            }
                        })
                    }
                    val result = requestChat(base, profile.apiKey, body) { delta ->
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

    Box(Modifier.fillMaxSize()) {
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
                IconButton(onClick = { newChatConfirm = true }, modifier = Modifier.size(42.dp)) {
                    Icon(Icons.Outlined.Add, "新建对话", tint = SunColors.OnTopBar, modifier = Modifier.size(20.dp))
                }
                Box {
                    IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(42.dp)) {
                        Icon(Icons.Default.MoreVert, "会话操作", tint = SunColors.OnTopBar, modifier = Modifier.size(20.dp))
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(text = { Text("模型设置") }, onClick = {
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
                TabChip("历史", tab == 2) { tab = 2 }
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
            } else if (tab == 1) {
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
            } else {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(sessions, key = { it.id }) { session ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                .background(if (session.id == activeSessionId) SunColors.AccentSoft else SunColors.Surface2)
                                .border(1.dp, SunColors.PaneDivider, RoundedCornerShape(10.dp))
                                .clickable { selectSession(session) }
                                .padding(horizontal = 10.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    session.title.ifBlank { "新的对话" },
                                    color = if (session.id == activeSessionId) SunColors.Accent else SunColors.TextPrimary,
                                    fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    "${session.messages.size} 条消息 · ${session.traces.size} 步",
                                    color = SunColors.TextTertiary, fontSize = 9.sp
                                )
                            }
                            Text(
                                "×", color = SunColors.TextTertiary, fontSize = 16.sp,
                                modifier = Modifier.clickable { deleteSession(session.id) }.padding(horizontal = 8.dp)
                            )
                        }
                    }
                }
            }
        }

        // ---- 底部状态栏 ----
        val totalTokens = tokenPrompt + tokenOutput
        val contextLimit = currentProfile().contextTokens.coerceAtLeast(1)
        val cachePercent = (tokenCache * 100 / contextLimit).coerceIn(0, 100)
        if (statusPanel != null) {
            var dragY by remember { mutableStateOf(0f) }
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(12.dp)).background(SunColors.AccentSoft)
                    .border(1.dp, SunColors.AccentLine, RoundedCornerShape(12.dp))
                    .pointerInput(Unit) {
                        detectVerticalDragGestures(
                            onDragStart = { dragY = 0f },
                            onDragEnd = { if (dragY > 40f) statusPanel = null; dragY = 0f },
                            onDragCancel = { dragY = 0f }
                        ) { change, dragAmount ->
                            change.consume()
                            dragY += dragAmount
                        }
                    }
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Text("工作区", color = SunColors.Accent, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(5.dp))
                StatRow("轮次", "${messages.count { it.fromUser }}", Icons.Outlined.Forum, SunColors.Accent)
                StatRow("步骤", "${traces.size}", Icons.Outlined.Layers, SunColors.Folder)
                StatRow("缓存上下文", "$tokenCache token · $cachePercent%", Icons.Outlined.Cached, SunColors.Success)
                StatRow("总 token", "$totalTokens", Icons.Outlined.Memory, SunColors.CodeKeyword)
                StatRow("输入", "$tokenPrompt token", color = SunColors.CodeString)
                StatRow("输出", "$tokenOutput token", color = SunColors.CodeNumber)
                StatRow("会话", "${sessions.size} 个 · 当前 ${title.ifBlank { "新的对话" }}", color = SunColors.TextSecondary)
                Spacer(Modifier.height(3.dp))
                Text("下滑关闭 · 再点查看收起", color = SunColors.TextTertiary, fontSize = 9.sp)
            }
        }
        val roundsAnim by animateIntAsState(messages.count { it.fromUser }, label = "rounds")
        val stepsAnim by animateIntAsState(traces.size, label = "steps")
        val cacheAnim by animateIntAsState(cachePercent, label = "cache")
        val totalAnim by animateIntAsState(totalTokens, label = "total")
        Row(
            Modifier.fillMaxWidth().background(SunColors.Surface1)
                .clickable { statusPanel = if (statusPanel == null) "workspace" else null }
                .padding(horizontal = 12.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            StatusMetric(Icons.Outlined.Forum, "$roundsAnim", SunColors.Accent)
            Spacer(Modifier.width(10.dp))
            StatusMetric(Icons.Outlined.Layers, "$stepsAnim", SunColors.Folder)
            Spacer(Modifier.width(10.dp))
            StatusMetric(Icons.Outlined.Cached, "$cacheAnim%", SunColors.Success)
            Spacer(Modifier.width(10.dp))
            StatusMetric(Icons.Outlined.Memory, "$totalAnim", SunColors.CodeKeyword)
            Spacer(Modifier.weight(1f))
            Text(if (statusPanel == null) "查看 ▴" else "收起 ▾", color = SunColors.Accent, fontSize = 9.sp)
        }

        // ---- 底部输入区 ----
        Column(Modifier.fillMaxWidth().background(SunColors.Surface2).padding(horizontal = 8.dp, vertical = 6.dp)) {
            Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                var modelMenu by remember { mutableStateOf(false) }
                val activeProfile = currentProfile()
                Box {
                    Text(
                        "${activeProfile.provider} · ${activeProfile.model.ifBlank { "未选模型" }}",
                        color = SunColors.Accent, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clip(RoundedCornerShape(9.dp)).background(SunColors.AccentSoft)
                            .clickable {
                                modelMenu = true
                                if (modelCatalog.isEmpty() && !catalogLoading) refreshCatalog()
                            }
                            .padding(horizontal = 9.dp, vertical = 4.dp)
                    )
                    DropdownMenu(expanded = modelMenu, onDismissRequest = { modelMenu = false }) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    if (catalogLoading) "正在获取全部模型…" else "刷新全部模型列表",
                                    color = SunColors.Accent, fontSize = 10.sp
                                )
                            },
                            onClick = { refreshCatalog() }
                        )
                        profiles.forEach { profile ->
                            val models = modelCatalog[profile.id].orEmpty()
                                .ifEmpty { listOfNotNull(profile.model.takeIf { it.isNotBlank() }) }
                            Text(
                                profile.provider.ifBlank { "未命名供应商" },
                                color = SunColors.Accent, fontSize = 9.sp,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                            )
                            if (models.isEmpty()) {
                                DropdownMenuItem(
                                    text = { Text("（该分组还没有模型，点上方刷新）", color = SunColors.TextTertiary, fontSize = 9.5.sp) },
                                    enabled = false,
                                    onClick = {}
                                )
                            }
                            models.forEach { name ->
                                val selected = profile.id == activeProfileId && name == profile.model
                                DropdownMenuItem(
                                    text = {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                name,
                                                color = if (selected) SunColors.Accent else SunColors.TextPrimary,
                                                fontSize = 11.sp, modifier = Modifier.weight(1f),
                                                maxLines = 1, overflow = TextOverflow.Ellipsis
                                            )
                                            if (selected) Text("✓", color = SunColors.Accent, fontSize = 10.sp)
                                        }
                                    },
                                    onClick = {
                                        val idx = profiles.indexOfFirst { it.id == profile.id }
                                        if (idx >= 0) profiles[idx] = profiles[idx].copy(model = name)
                                        activeProfileId = profile.id
                                        saveProfiles()
                                        modelMenu = false
                                    }
                                )
                            }
                        }
                        DropdownMenuItem(text = { Text("模型设置…") }, onClick = {
                            modelMenu = false
                            configOpen = true
                        })
                    }
                }
                Spacer(Modifier.weight(1f))
                Text(
                    when {
                        activeProfile.baseUrl.isBlank() -> "未配置接口"
                        activeProfile.apiKey.isBlank() -> "本地 / 无 Key 模式"
                        else -> "已连接配置"
                    },
                    color = if (activeProfile.baseUrl.isBlank()) SunColors.Warning else SunColors.TextTertiary,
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
    }

    if (newChatConfirm) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { newChatConfirm = false },
            containerColor = SunColors.AccentSoft,
            shape = RoundedCornerShape(24.dp),
            title = { Text("新建对话", color = SunColors.Accent, fontSize = 16.sp) },
            text = {
                Text(
                    if (messages.isEmpty()) "创建一个新的对话？"
                    else "当前对话有 ${messages.size} 条消息，新建后仍保存在历史记录里。",
                    color = SunColors.TextSecondary, fontSize = 12.sp
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    newChatConfirm = false
                    startNewSession()
                }) { Text("新建", color = SunColors.Accent, fontSize = 13.sp) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { newChatConfirm = false }) {
                    Text("取消", color = SunColors.TextSecondary, fontSize = 13.sp)
                }
            }
        )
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
        XiaojiSettingsDialog(
            profiles = profiles,
            activeProfileId = activeProfileId,
            onSelect = { id ->
                activeProfileId = id
                saveProfiles()
            },
            onChanged = { saveProfiles() },
            modelCatalog = modelCatalog,
            catalogLoading = catalogLoading,
            catalogError = catalogError,
            onRefreshCatalog = { refreshCatalog() },
            onDismiss = { configOpen = false }
        )
    }
}

/** 小记内部的设置页：多供应商、多模型、自定义参数与增删改。 */
@Composable
private fun XiaojiSettingsDialog(
    profiles: MutableList<AiProfile>,
    activeProfileId: Long,
    onSelect: (Long) -> Unit,
    onChanged: () -> Unit,
    modelCatalog: Map<Long, List<String>>,
    catalogLoading: Boolean,
    catalogError: String,
    onRefreshCatalog: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var editorTarget by remember { mutableStateOf<AiProfile?>(null) }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(Modifier.fillMaxSize().background(SunColors.Surface1).navigationBarsPadding()) {
            Row(
                Modifier.fillMaxWidth().background(SunColors.AccentSoft).statusBarsPadding()
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onDismiss, modifier = Modifier.size(42.dp)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", tint = SunColors.Accent, modifier = Modifier.size(20.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text("小记设置", color = SunColors.Accent, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Text(
                        when {
                            catalogLoading -> "正在获取全部模型…"
                            catalogError.isNotBlank() -> "运行失败：${catalogError.lineSequence().firstOrNull() ?: ""}"
                            else -> "模型供应商与参数"
                        },
                        color = if (catalogError.isNotBlank()) SunColors.Danger else SunColors.TextSecondary,
                        fontSize = 9.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    "刷新模型", color = SunColors.Accent, fontSize = 10.sp,
                    modifier = Modifier.clickable { onRefreshCatalog() }.padding(horizontal = 8.dp, vertical = 6.dp)
                )
            }
            LazyColumn(Modifier.fillMaxWidth().weight(1f), contentPadding = PaddingValues(12.dp)) {
                item {
                    Text("模型供应商", color = SunColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(6.dp))
                }
                items(profiles, key = { it.id }) { profile ->
                    val models = modelCatalog[profile.id].orEmpty()
                    Column(
                        Modifier.fillMaxWidth().padding(vertical = 4.dp)
                            .clip(RoundedCornerShape(10.dp)).background(SunColors.Surface2)
                            .border(1.dp, SunColors.PaneDivider, RoundedCornerShape(10.dp))
                            .clickable { onSelect(profile.id) }
                            .padding(10.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    profile.provider.ifBlank { "未命名供应商" },
                                    color = SunColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium
                                )
                                Text(
                                    profile.baseUrl.ifBlank { "未填接口地址" },
                                    color = SunColors.TextTertiary, fontSize = 9.sp,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (profile.id == activeProfileId) {
                                Text("使用中", color = SunColors.Accent, fontSize = 9.sp)
                                Spacer(Modifier.width(8.dp))
                            }
                            Text(
                                "编辑", color = SunColors.Accent, fontSize = 10.sp,
                                modifier = Modifier.clickable { editorTarget = profile }.padding(horizontal = 5.dp, vertical = 3.dp)
                            )
                            Text(
                                "×", color = SunColors.TextTertiary, fontSize = 15.sp,
                                modifier = Modifier.clickable {
                                    if (profiles.size > 1) {
                                        profiles.removeAll { it.id == profile.id }
                                        if (activeProfileId == profile.id) profiles.firstOrNull()?.let { onSelect(it.id) }
                                        onChanged()
                                    } else {
                                        Toast.makeText(context, "至少保留一个模型配置", Toast.LENGTH_SHORT).show()
                                    }
                                }.padding(horizontal = 5.dp)
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "上下文 ${profile.contextTokens} · 最大 token ${profile.maxTokens} · 推理 ${profile.reasoning}",
                            color = SunColors.TextTertiary, fontSize = 9.sp
                        )
                        Spacer(Modifier.height(5.dp))
                        if (models.isEmpty()) {
                            Text(
                                "模型：${profile.model.ifBlank { "未选" }}（点右上角刷新获取全部）",
                                color = SunColors.TextSecondary, fontSize = 9.5.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                        } else {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                items(models) { name ->
                                    Text(
                                        name,
                                        color = if (name == profile.model) SunColors.Accent else SunColors.TextSecondary,
                                        fontSize = 9.5.sp,
                                        modifier = Modifier.clip(RoundedCornerShape(7.dp))
                                            .background(if (name == profile.model) SunColors.AccentSoft else Color.Transparent)
                                            .border(1.dp, SunColors.PaneDivider, RoundedCornerShape(7.dp))
                                            .clickable {
                                                val idx = profiles.indexOfFirst { it.id == profile.id }
                                                if (idx >= 0) profiles[idx] = profiles[idx].copy(model = name)
                                                onSelect(profile.id)
                                                onChanged()
                                            }
                                            .padding(horizontal = 7.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }
                    }
                }
                item {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "＋ 添加模型供应商 / 模型",
                        color = SunColors.Accent, fontSize = 11.sp,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .background(SunColors.AccentSoft).clickable {
                                editorTarget = AiProfile(
                                    id = (profiles.maxOfOrNull { it.id } ?: 0L) + 1,
                                    provider = "自定义供应商",
                                    baseUrl = "",
                                    apiKey = "",
                                    model = ""
                                )
                            }.padding(horizontal = 12.dp, vertical = 9.dp)
                    )
                    Spacer(Modifier.height(10.dp))
                }
                val target = editorTarget
                if (target != null) {
                    item(key = "editor-${target.id}") {
                        ProfileEditor(
                            initial = target,
                            onSave = { saved ->
                                val idx = profiles.indexOfFirst { it.id == saved.id }
                                if (idx >= 0) profiles[idx] = saved else profiles.add(saved)
                                onSelect(saved.id)
                                onChanged()
                                editorTarget = null
                            },
                            onCancel = { editorTarget = null }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileEditor(
    initial: AiProfile,
    onSave: (AiProfile) -> Unit,
    onCancel: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var provider by remember(initial.id) { mutableStateOf(initial.provider) }
    var baseUrl by remember(initial.id) { mutableStateOf(initial.baseUrl) }
    var apiKey by remember(initial.id) { mutableStateOf(initial.apiKey) }
    var model by remember(initial.id) { mutableStateOf(initial.model) }
    var temperature by remember(initial.id) { mutableStateOf(initial.temperature.toString()) }
    var maxTokens by remember(initial.id) { mutableStateOf(initial.maxTokens.toString()) }
    var maxRetries by remember(initial.id) { mutableStateOf(initial.maxRetries.toString()) }
    var contextTokens by remember(initial.id) { mutableStateOf(initial.contextTokens.toString()) }
    var reasoning by remember(initial.id) { mutableStateOf(initial.reasoning) }
    var fetchedModels by remember(initial.id) { mutableStateOf<List<String>>(emptyList()) }
    var fetchError by remember(initial.id) { mutableStateOf("") }
    var fetching by remember(initial.id) { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(SunColors.Surface2).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(if (initial.provider.isBlank()) "添加模型" else "编辑模型", color = SunColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("OpenAI 兼容", "第三方模型", "自定义模型").forEach { label ->
                Text(
                    label, color = SunColors.Accent, fontSize = 9.5.sp,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(SunColors.AccentSoft)
                        .clickable { provider = label }.padding(horizontal = 7.dp, vertical = 4.dp)
                )
            }
        }
        ConfigField("供应商名称", provider) { provider = it }
        ConfigField("接口地址（例如 https://api.example.com/v1）", baseUrl) { baseUrl = it }
        ConfigField("API Key", apiKey) { apiKey = it }
        ConfigField("模型 ID", model) { model = it }
        androidx.compose.material3.TextButton(
            onClick = {
                if (fetching) return@TextButton
                fetching = true
                fetchError = ""
                scope.launch {
                    val result = withContext(Dispatchers.IO) { fetchModels(baseUrl, apiKey) }
                    fetchedModels = result.models
                    fetchError = result.error
                    fetching = false
                    if (result.models.isEmpty()) {
                        Toast.makeText(context, "运行失败：${result.error}", Toast.LENGTH_SHORT).show()
                    }
                }
            },
            enabled = !fetching
        ) { Text(if (fetching) "获取中…" else "从接口获取模型列表", fontSize = 10.sp, color = SunColors.Accent) }
        if (fetchError.isNotBlank()) {
            Text("运行失败：$fetchError", color = SunColors.Danger, fontSize = 9.5.sp, lineHeight = 14.sp)
        }
        if (fetchedModels.isNotEmpty()) {
            Text("全部可用模型（${fetchedModels.size}）", color = SunColors.TextTertiary, fontSize = 10.sp)
            Column(
                Modifier.fillMaxWidth().heightIn(max = 200.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                fetchedModels.forEach { name ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                            .background(if (name == model) SunColors.AccentSoft else SunColors.Surface3)
                            .border(1.dp, SunColors.PaneDivider, RoundedCornerShape(8.dp))
                            .clickable { model = name }
                            .padding(horizontal = 9.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            name, color = if (name == model) SunColors.Accent else SunColors.TextPrimary,
                            fontSize = 10.5.sp, modifier = Modifier.weight(1f),
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                        if (name == model) Text("✓", color = SunColors.Accent, fontSize = 10.sp)
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) { ConfigField("温度 (0-2)", temperature) { temperature = it } }
            Box(Modifier.weight(1f)) { ConfigField("最大 token 数", maxTokens) { maxTokens = it } }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) { ConfigField("上下文上限 (token)", contextTokens) { contextTokens = it } }
            Box(Modifier.weight(1f)) { ConfigField("最大重试次数 (0-5)", maxRetries) { maxRetries = it } }
        }
        Text("推理等级", color = SunColors.TextTertiary, fontSize = 10.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("默认", "低", "中", "高").forEach { level ->
                Text(
                    level,
                    color = if (reasoning == level) SunColors.Accent else SunColors.TextSecondary,
                    fontSize = 10.sp,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp))
                        .background(if (reasoning == level) SunColors.AccentSoft else SunColors.Surface3)
                        .border(1.dp, SunColors.PaneDivider, RoundedCornerShape(8.dp))
                        .clickable { reasoning = level }
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                )
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            androidx.compose.material3.TextButton(onClick = onCancel) {
                Text("取消", color = SunColors.TextSecondary, fontSize = 12.sp)
            }
            androidx.compose.material3.TextButton(onClick = {
                if (baseUrl.isBlank() || model.isBlank()) {
                    Toast.makeText(context, "接口地址和模型 ID 不能为空", Toast.LENGTH_SHORT).show()
                    return@TextButton
                }
                onSave(
                    initial.copy(
                        provider = provider.trim().ifBlank { "自定义供应商" },
                        baseUrl = baseUrl.trim(),
                        apiKey = apiKey.trim(),
                        model = model.trim(),
                        temperature = temperature.toFloatOrNull()?.coerceIn(0f, 2f) ?: initial.temperature,
                        maxTokens = maxTokens.toIntOrNull()?.coerceIn(128, 32768) ?: initial.maxTokens,
                        maxRetries = maxRetries.toIntOrNull()?.coerceIn(0, 5) ?: initial.maxRetries,
                        contextTokens = contextTokens.toIntOrNull()?.coerceIn(1024, 2_000_000) ?: initial.contextTokens,
                        reasoning = reasoning
                    )
                )
            }) { Text("保存", color = SunColors.Accent, fontSize = 12.sp) }
        }
    }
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
            modifier = Modifier.fillMaxWidth().padding(top = 3.dp)
                .clip(RoundedCornerShape(8.dp)).background(SunColors.Surface2)
                .border(1.dp, SunColors.PaneDivider, RoundedCornerShape(8.dp))
                .padding(horizontal = 8.dp, vertical = 6.dp)
        )
    }
}

private val QUICK_PROMPTS = listOf(
    "/排错", "/解释代码", "/逆向分析", "/Smali 解析", "/优化性能"
)

@Composable
private fun StatRow(
    label: String,
    value: String,
    icon: ImageVector? = null,
    color: Color = SunColors.TextSecondary
) {
    Row(Modifier.fillMaxWidth().padding(vertical = 1.5.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            PulsingIcon(icon, color, 11.dp)
            Spacer(Modifier.width(5.dp))
        }
        Text(label, color = SunColors.TextTertiary, fontSize = 10.sp)
        Spacer(Modifier.weight(1f))
        Text(value, color = color, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun StatusMetric(icon: ImageVector, text: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        PulsingIcon(icon, color, 10.dp)
        Spacer(Modifier.width(3.dp))
        Text(text, color = color, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
    }
}

/** 图标光影：内圈图标呼吸，外圈同色光晕缓慢扩散。 */
@Composable
private fun PulsingIcon(icon: ImageVector, color: Color, iconSize: Dp) {
    val transition = rememberInfiniteTransition(label = "icon-glow")
    val pulse by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1100, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "glow"
    )
    Box(Modifier.size(iconSize * 1.5f), contentAlignment = Alignment.Center) {
        Box(
            Modifier.size(iconSize)
                .graphicsLayer { alpha = pulse * 0.40f; scaleX = 1.7f; scaleY = 1.7f }
                .background(color, CircleShape)
        )
        Icon(
            icon, null, tint = color.copy(alpha = 0.5f + 0.5f * pulse),
            modifier = Modifier.size(iconSize)
        )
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
    var textExpanded by remember(msg.id) { mutableStateOf(false) }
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
            val collapsible = msg.text.length > 800
            val shownText = if (collapsible && !textExpanded) msg.text.take(500) + "\n…" else msg.text
            if (msg.failed) {
                Text(
                    shownText,
                    color = SunColors.Danger,
                    fontSize = 12.5.sp,
                    lineHeight = 19.sp
                )
            } else {
                MarkdownMessage(shownText)
            }
            if (collapsible) {
                Text(
                    if (textExpanded) "收起" else "展开全文（${msg.text.length} 字符）",
                    color = SunColors.Accent, fontSize = 9.5.sp,
                    modifier = Modifier.clickable { textExpanded = !textExpanded }.padding(top = 4.dp)
                )
            }
            if (msg.context.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text("📎 已附带附件内容", color = SunColors.TextTertiary, fontSize = 9.5.sp)
            }
        }
    }
    if (hoverCopy) {
        Dialog(onDismissRequest = { hoverCopy = false }) {
            Column(
                Modifier.width(210.dp).clip(RoundedCornerShape(12.dp))
                    .background(SunColors.AccentSoft).padding(vertical = 4.dp)
            ) {
                Text(
                    "消息操作", color = SunColors.Accent, fontSize = 9.sp,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 3.dp)
                )
                listOf(
                    "复制" to onCopy,
                    "重新生成" to onRegenerate,
                    "发送到编辑器" to onSendToEditor,
                    "删除本条" to onDelete
                ).forEach { (label, action) ->
                    Text(
                        label,
                        color = if (label == "删除本条") SunColors.Danger else SunColors.TextPrimary,
                        fontSize = 12.sp,
                        modifier = Modifier.fillMaxWidth()
                            .clickable { hoverCopy = false; action() }
                            .padding(horizontal = 12.dp, vertical = 9.dp)
                    )
                }
            }
        }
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

internal data class ChatResult(val ok: Boolean, val fullText: String = "", val error: String = "")

/** OpenAI 兼容 /chat/completions 请求；支持 SSE 流式增量。 */
internal suspend fun requestChat(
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
        val reader = connection.inputStream.bufferedReader(Charsets.UTF_8)
        if (!body.optBoolean("stream", true)) {
            // 非流式：一次读完，取 choices[0].message.content。
            val raw = reader.readText()
            val content = runCatching {
                JSONObject(raw).optJSONArray("choices")?.optJSONObject(0)
                    ?.optJSONObject("message")?.optString("content").orEmpty()
            }.getOrDefault("")
            if (content.isNotEmpty()) onDelta(content)
            return@withContext if (content.isEmpty()) {
                ChatResult(false, error = raw.take(300).ifBlank { "模型没有返回内容" })
            } else {
                ChatResult(true, content)
            }
        }
        val full = StringBuilder()
        var line: String?
        while (reader.readLine().also { line = it } != null) {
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

/** 获取模型列表的结果：失败时带上原因，供界面显示“运行失败”。 */
internal data class ModelFetchResult(val models: List<String> = emptyList(), val error: String = "")

private suspend fun fetchModels(baseUrl: String, apiKey: String): ModelFetchResult = withContext(Dispatchers.IO) {
    var conn: HttpURLConnection? = null
    try {
        conn = (URL("${baseUrl.trimEnd('/')}/models").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 15_000
            setRequestProperty("Authorization", "Bearer ${apiKey.trim()}")
        }
        val code = conn.responseCode
        if (code !in 200..299) {
            val err = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty().take(160)
            return@withContext ModelFetchResult(error = "HTTP $code ${err.ifBlank { conn.responseMessage.orEmpty() }}".trim())
        }
        val text = conn.inputStream.bufferedReader().use { it.readText() }
        val arr = JSONObject(text).optJSONArray("data")
            ?: return@withContext ModelFetchResult(error = "返回格式不正确（缺少 data 列表）")
        val models = (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.optString("id") }.filter { it.isNotBlank() }
        if (models.isEmpty()) ModelFetchResult(error = "接口返回了空模型列表")
        else ModelFetchResult(models = models)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        ModelFetchResult(error = e.message ?: "网络异常")
    } finally {
        runCatching { conn?.disconnect() }
    }
}
