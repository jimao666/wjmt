package com.suibian.sunfile.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONArray
import org.json.JSONObject
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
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
 * 说明：这一版只实现界面与本地交互（消息列表、输入、轨迹记录、会话内清空/导出/复制），
 * 不包含真实网络请求与模型调用 —— 项目原本没有 AI 后端，这里不伪造“已接入”的能力。
 * 请求、重试、token 统计等数据结构已经预留，接入后端时只需在 send() 里发起调用。
 */

/** 会话中的一条消息 */
private data class XiaojiMessage(
    val id: Long,
    val fromUser: Boolean,
    val text: String,
    val thinking: String = "",
    val failed: Boolean = false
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
    RUNNING("进行中"), OK("成功"), FAILED("失败"), RETRIED("已重试")
}

/**
 * 小记 AI 助手页面。
 * [onBack] 返回上一页。
 */
@Composable
fun XiaojiAiPage(
    onBack: () -> Unit,
    initialText: String = "",
    requestKey: Int = 0
) {
    val context = LocalContext.current
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

    var tab by remember { mutableIntStateOf(0) }
    var title by remember(initialText) { mutableStateOf(if (initialText.isNotBlank()) initialText.take(12) else "新的对话") }
    var renaming by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var configOpen by remember { mutableStateOf(false) }
    var draft by remember(initialText) { mutableStateOf(TextFieldValue(initialText)) }
    var generating by remember { mutableStateOf(false) }
    var nextId by remember { mutableLongStateOf(1L) }
    var tokenCache by remember { mutableIntStateOf(0) }
    var tokenPrompt by remember { mutableIntStateOf(0) }
    var tokenOutput by remember { mutableIntStateOf(0) }

    val messages = remember { mutableStateListOf<XiaojiMessage>() }
    val traces = remember { mutableStateListOf<XiaojiTrace>() }
    val expandedTraces = remember { mutableStateListOf<Long>() }
    // 从编辑器带过来的选中内容只在进入页面时写入一次，避免重组重复添加消息。
    LaunchedEffect(initialText, requestKey) {
        if (initialText.isNotBlank()) {
            messages.clear()
            traces.clear()
            tokenPrompt = 0
            tokenOutput = 0
            messages.add(XiaojiMessage(nextId++, true, initialText))
            tokenPrompt += estimateTokens(initialText)
            traces.add(XiaojiTrace(nextId++, "从编辑器发送选区", TraceStatus.OK, "已接收 ${initialText.length} 个字符", costMs = 0L))
        }
    }

    fun addTrace(title: String, status: TraceStatus, detail: String = "", retries: Int = 0, cost: Long = 0L) {
        traces.add(0, XiaojiTrace(nextId++, title, status, detail, retries, costMs = cost))
    }

    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var activeJob by remember { mutableStateOf<Job?>(null) }

    fun send(overrideText: String? = null) {
        val text = (overrideText ?: draft.text).trim()
        if (text.isEmpty() || generating) return
        val prefs = PrefsStore.get(context).prefs.value
        messages.add(XiaojiMessage(nextId++, true, text))
        tokenPrompt += estimateTokens(text)
        draft = TextFieldValue("")
        if (title == "新的对话") title = text.take(12)
        if (prefs.aiApiKey.isBlank()) {
            Toast.makeText(context, "请先在设置中填写小记 AI 的 API Key", Toast.LENGTH_SHORT).show()
            addTrace("发送失败 · 未配置 API Key", TraceStatus.FAILED, "请到 设置 > 小记 AI 填写接口地址、Key 和模型")
            return
        }
        val base = prefs.aiBaseUrl.trimEnd('/')
        val model = prefs.aiModel.ifBlank { "gpt-4o-mini" }
        val started = System.currentTimeMillis()
        generating = true
        addTrace("请求模型 · $model", TraceStatus.RUNNING, "POST $base/chat/completions")
        val assistantId: Long = nextId++
        messages.add(XiaojiMessage(assistantId, false, ""))
        activeJob = scope.launch {
            var lastError = "请求失败"
            val maxRetries = prefs.aiMaxRetries.coerceIn(0, 5)
            var attempt = 0
            var accumulated = ""
            while (attempt <= maxRetries) {
                try {
                    val body = JSONObject().apply {
                        put("model", model)
                        put("stream", true)
                        put("temperature", prefs.aiTemperature.toDouble())
                        put("max_tokens", prefs.aiMaxTokens)
                        put("messages", JSONArray().apply {
                            put(JSONObject().put("role", "user").put("content", text))
                        })
                    }
                    val result = withContext(Dispatchers.IO) {
                        requestChat(base, prefs.aiApiKey, body) { delta ->
                            if (delta.isNotEmpty()) {
                                accumulated += delta
                                val idx = messages.indexOfFirst { it.id == assistantId }
                                if (idx >= 0) messages[idx] = messages[idx].copy(text = accumulated)
                            }
                        }
                    }
                    if (result.ok) {
                        tokenOutput += estimateTokens(result.fullText)
                        addTrace("模型回复完成 · $model", TraceStatus.OK, "耗时 ${System.currentTimeMillis() - started}ms，共 ${result.fullText.length} 字符", retries = attempt, cost = System.currentTimeMillis() - started)
                        generating = false
                        return@launch
                    }
                    lastError = result.error
                    if (attempt < maxRetries) {
                        addTrace("已重试模型请求 (${attempt + 1}/$maxRetries)", TraceStatus.RETRIED, lastError, retries = attempt + 1, cost = System.currentTimeMillis() - started)
                        kotlinx.coroutines.delay(800L * (attempt + 1))
                    }
                } catch (e: Exception) {
                    lastError = e.message ?: "请求异常"
                    if (attempt < maxRetries) {
                        addTrace("已重试模型请求 (${attempt + 1}/$maxRetries)", TraceStatus.RETRIED, lastError, retries = attempt + 1, cost = System.currentTimeMillis() - started)
                        kotlinx.coroutines.delay(800L * (attempt + 1))
                    }
                }
                attempt++
            }
            addTrace("模型请求失败 · $model", TraceStatus.FAILED, lastError, retries = maxRetries, cost = System.currentTimeMillis() - started)
            val failIdx = messages.indexOfFirst { it.id == assistantId }
            val failedMsg = XiaojiMessage(assistantId, false, "请求失败：$lastError", failed = true)
            if (failIdx >= 0) messages[failIdx] = failedMsg else messages.add(failedMsg)
            generating = false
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
                            messages.clear(); traces.clear(); tokenPrompt = 0; tokenOutput = 0
                        })
                        DropdownMenuItem(text = { Text("删除会话") }, onClick = {
                            menuOpen = false
                            messages.clear(); traces.clear(); title = "新的对话"
                            Toast.makeText(context, "会话已清空（本地未持久化）", Toast.LENGTH_SHORT).show()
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
            }
        }

        // ---- 中间内容 ----
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (tab == 0) {
                val listState = rememberLazyListState()
                if (messages.isEmpty()) {
                    Column(
                        Modifier.fillMaxSize().padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text("小记 AI 助手", color = SunColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "可以问我代码问题、让它读文件或排错。\n当前版本未接入模型接口，先展示界面能力。",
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
                                onDelete = { messages.remove(msg) },
                                onRegenerate = {
                                    val lastUser = messages.lastOrNull { it.fromUser }?.text
                                    if (lastUser != null) {
                                        addTrace("重新生成 · ${lastUser.take(16)}", TraceStatus.OK, "重新请求模型")
                                        send(lastUser)
                                    }
                                }
                            )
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

        // ---- 底部状态栏 ----
        Row(
            Modifier.fillMaxWidth().background(SunColors.Surface1).padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("轮次 ${messages.count { it.fromUser }} · 步骤 ${traces.size}", color = SunColors.TextTertiary, fontSize = 9.sp)
            Spacer(Modifier.weight(1f))
            Text(
                "缓存 $tokenCache · 输入 $tokenPrompt · 输出 $tokenOutput",
                color = SunColors.TextTertiary, fontSize = 9.sp, fontFamily = FontFamily.Monospace
            )
        }

        // ---- 底部输入区 ----
        Column(Modifier.fillMaxWidth().background(SunColors.Surface2).padding(horizontal = 8.dp, vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                IconButton(onClick = { Toast.makeText(context, "附件：后续接入文件选择", Toast.LENGTH_SHORT).show() }, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Outlined.Add, "附件", tint = SunColors.TextSecondary, modifier = Modifier.size(20.dp))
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
                                activeJob?.cancel()
                                generating = false
                                addTrace("已停止生成", TraceStatus.OK, "用户中断请求")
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
            onConfirm = { name -> if (name.isNotBlank()) title = name; renaming = false }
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
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("小记 AI 模型参数", color = SunColors.TextPrimary, fontSize = 16.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ConfigField("接口地址", baseUrl) { baseUrl = it }
                ConfigField("API Key", apiKey) { apiKey = it }
                ConfigField("模型", model) { model = it }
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
    onRegenerate: () -> Unit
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
            Text(
                msg.text,
                color = if (msg.failed) SunColors.Danger else SunColors.TextPrimary,
                fontSize = 12.5.sp,
                lineHeight = 19.sp
            )
        }
    }
    DropdownMenu(expanded = hoverCopy, onDismissRequest = { hoverCopy = false }) {
        DropdownMenuItem(text = { Text("复制") }, onClick = { hoverCopy = false; onCopy() })
        DropdownMenuItem(text = { Text("重新生成") }, onClick = { hoverCopy = false; onRegenerate() })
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
            Text("›", color = color, fontSize = 12.sp)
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
    onDelta: (String) -> Unit
): ChatResult = withContext(Dispatchers.IO) {
    var conn: HttpURLConnection? = null
    try {
        conn = (URL("$baseUrl/chat/completions").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20_000
            readTimeout = 120_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Authorization", "Bearer $apiKey")
        }
        conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        if (code !in 200..299) {
            val err = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty().take(500)
            return@withContext ChatResult(false, error = "HTTP $code ${err.ifBlank { conn.responseMessage.orEmpty() }}")
        }
        val stream = conn.inputStream.bufferedReader(Charsets.UTF_8)
        val full = StringBuilder()
        var line: String?
        while (stream.readLine().also { line = it } != null) {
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
        val usage = conn.getHeaderField("x-usage-cache")
        if (usage != null) { /* reserved */ }
        return@withContext ChatResult(true, full.toString())
    } catch (e: Exception) {
        ChatResult(false, error = e.message ?: "网络异常")
    } finally {
        runCatching { conn?.disconnect() }
    }
}
