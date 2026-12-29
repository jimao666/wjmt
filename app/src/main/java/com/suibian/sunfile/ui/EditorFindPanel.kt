package com.suibian.sunfile.ui

import android.content.Context
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.PopupProperties
import com.suibian.sunfile.ui.theme.SunColors
import org.json.JSONArray
import java.util.regex.Pattern

internal data class EditorFindOptions(
    val regex: Boolean = false, val whole: Boolean = false, val caseSensitive: Boolean = false
) {
    fun pattern(query: String): Pattern {
        val body = if (regex) query else Pattern.quote(query)
        val source = if (whole) "(?<![\\p{L}\\p{N}_])(?:$body)(?![\\p{L}\\p{N}_])" else body
        return Pattern.compile(source, if (caseSensitive) 0 else Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE)
    }
}

internal class EditorFindHistory(context: Context) {
    private val prefs = context.getSharedPreferences("editor_find_history", Context.MODE_PRIVATE)
    private fun key(replace: Boolean) = if (replace) "replace" else "find"
    fun read(replace: Boolean): List<String> = runCatching {
        val array = JSONArray(prefs.getString(key(replace), "[]") ?: "[]")
        List(array.length()) { array.getString(it) }
    }.getOrDefault(emptyList())
    fun save(replace: Boolean, values: List<String>) {
        prefs.edit().putString(key(replace), JSONArray(values).toString()).apply()
    }
    fun add(replace: Boolean, text: String) {
        if (text.isEmpty() || text.length > 2048) return
        val previous = read(replace)
        if (previous.firstOrNull() != text) save(replace, (listOf(text) + (previous - text)).take(50))
    }
}

@Composable
internal fun EditorFindPanel(
    query: String, replacement: String, expanded: Boolean, options: EditorFindOptions,
    history: EditorFindHistory, index: Int, count: Int, symbols: Boolean,
    onFind: (String) -> Unit, onReplace: (String) -> Unit, onOptions: (EditorFindOptions) -> Unit,
    onMove: (Int) -> Unit, onSingle: () -> Unit, onAll: () -> Unit, onClose: () -> Unit
) {
    val dark = SunColors.Surface1.luminance() < .5f
    val bg = if (dark) SunColors.Surface2 else Color(0xfffafafa)
    val ink = if (dark) SunColors.TextPrimary else Color(0xff222222)
    var menu by remember { mutableStateOf(false) }
    var replaceFocused by remember { mutableStateOf(false) }
    var historyFor by remember { mutableStateOf<Boolean?>(null) }
    val findFocus = remember { FocusRequester() }
    val replaceFocus = remember { FocusRequester() }
    var findField by remember { mutableStateOf(TextFieldValue(query, TextRange(0, query.length))) }
    var replaceField by remember { mutableStateOf(TextFieldValue(replacement, TextRange(0, replacement.length))) }
    val invalid = remember(options, query) { options.regex && runCatching { options.pattern(query) }.isFailure }
    fun update(replace: Boolean, value: TextFieldValue) {
        if (replace) {
            replaceField = value
            if (value.text != replacement) onReplace(value.text)
        } else {
            findField = value
            if (value.text != query) onFind(value.text)
        }
    }
    fun move(delta: Int) {
        if (!invalid && query.isNotEmpty()) {
            history.add(false, query)
            onMove(delta)
        }
    }
    fun replace(all: Boolean) {
        if (expanded) {
            if (invalid || count == 0) return
            history.add(false, query)
            history.add(true, replacement)
        }
        if (all) onAll() else onSingle()
    }
    LaunchedEffect(query, replacement) {
        if (findField.text != query) findField = TextFieldValue(query, TextRange(0, query.length))
        if (replaceField.text != replacement) replaceField = TextFieldValue(replacement, TextRange(0, replacement.length))
    }
    LaunchedEffect(expanded) {
        replaceFocused = expanded
        if (expanded) {
            replaceField = replaceField.copy(selection = TextRange(0, replacement.length))
            replaceFocus.requestFocus()
        } else findFocus.requestFocus()
    }
    Column(Modifier.fillMaxWidth().background(bg)) {
        if (symbols) {
            Row(Modifier.fillMaxWidth().background(SunColors.Surface1).horizontalScroll(rememberScrollState())) {
                for (symbol in listOf("→", "/", "+", "−", "*", "=", "<", ">", "\\", "$", "^", ".", "?", "|", "(", ")", "[", "]", "{", "}", "_", ":", ";", ",", "\"", "'", "!")) {
                    Box(Modifier.size(50.dp, 36.dp).clickable {
                        val useReplace = expanded && replaceFocused
                        val field = if (useReplace) replaceField else findField
                        val insert = when (symbol) { "→" -> "\t"; "−" -> "-"; else -> symbol }
                        val a = field.selection.min
                        update(useReplace, TextFieldValue(field.text.replaceRange(a, field.selection.max, insert), TextRange(a + insert.length)))
                        (if (useReplace) replaceFocus else findFocus).requestFocus()
                    }, contentAlignment = Alignment.Center) { Text(symbol, color = ink, fontSize = 16.sp) }
                }
            }
        }
        HorizontalDivider(color = ink.copy(alpha = .22f))
        for (isReplace in listOf(false, true)) {
            if (isReplace && !expanded) break
            val active = isReplace == replaceFocused
            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(start = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (isReplace) "替换" else "查找", color = ink, fontSize = 14.sp)
                Spacer(Modifier.width(4.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        BasicTextField(
                            value = if (isReplace) replaceField else findField,
                            onValueChange = { update(isReplace, it) },
                            modifier = Modifier.weight(1f).focusRequester(if (isReplace) replaceFocus else findFocus)
                                .onFocusChanged { if (it.isFocused) replaceFocused = isReplace }.padding(vertical = 6.dp),
                            textStyle = TextStyle(color = ink, fontSize = 16.sp), singleLine = true,
                            cursorBrush = SolidColor(SunColors.Accent),
                            keyboardOptions = KeyboardOptions(imeAction = if (isReplace) ImeAction.Done else ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { move(1) }, onDone = { replace(false) })
                        )
                        if (!isReplace && query.isNotEmpty()) Text(
                            if (invalid) "正则无效" else "${(index + 1).coerceIn(0, count)}/$count",
                            color = if (invalid) MaterialTheme.colorScheme.error else SunColors.TextSecondary, fontSize = 11.sp
                        )
                    }
                    HorizontalDivider(thickness = if (active) 2.dp else 1.dp, color = ink.copy(alpha = if (active) .65f else .24f))
                }
                Box(Modifier.size(34.dp, 44.dp).clickable { historyFor = isReplace }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.ArrowDropDown, if (isReplace) "替换记录" else "查找记录", tint = ink)
                    HistoryPopup(historyFor == isReplace, isReplace, history, { historyFor = null }) { value ->
                        update(isReplace, TextFieldValue(value, TextRange(0, value.length)))
                        historyFor = null
                        (if (isReplace) replaceFocus else findFocus).requestFocus()
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            listOf("上个", "下个", "替换", "全部").forEachIndexed { i, label ->
                val enabled = i < 2 || (i == 2 && !expanded) || (expanded && count > 0 && !invalid)
                Box(Modifier.weight(1f).heightIn(min = 42.dp).clickable(enabled = enabled) {
                    when (i) { 0 -> move(-1); 1 -> move(1); 2 -> replace(false); else -> replace(true) }
                }, contentAlignment = Alignment.Center) {
                    Text(label, color = if (enabled) ink else ink.copy(alpha = .25f), fontSize = 14.sp)
                }
            }
            Box {
                Box(Modifier.size(40.dp, 42.dp).clickable { menu = true }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.MoreVert, "查找选项", tint = ink)
                }
                FindOptionsPopup(menu, { menu = false }) {
                    listOf("正则表达式" to options.regex, "全词匹配" to options.whole, "区分大小写" to options.caseSensitive).forEachIndexed { i, (name, checked) ->
                        DropdownMenuItem(modifier = Modifier.height(38.dp), contentPadding = PaddingValues(horizontal = 12.dp), text = { Text(name, color = ink, fontSize = 13.sp) }, trailingIcon = { Checkbox(checked, null, Modifier.size(18.dp)) }, onClick = {
                            onOptions(when (i) { 0 -> options.copy(regex = !checked); 1 -> options.copy(whole = !checked); else -> options.copy(caseSensitive = !checked) })
                        })
                    }
                    DropdownMenuItem(modifier = Modifier.height(38.dp), contentPadding = PaddingValues(horizontal = 12.dp), text = { Text("关闭", color = ink, fontSize = 13.sp) }, onClick = { menu = false; onClose() })
                }
            }
        }
    }
}

private val historyInk = Color(0xff242933)
private val historyMuted = Color(0xff697484)
private val historyBlue = Color(0xff2169d5)

@Composable
private fun HistoryPopup(open: Boolean, replace: Boolean, history: EditorFindHistory,
    dismiss: () -> Unit, choose: (String) -> Unit) {
    val state = remember { MutableTransitionState(false) }
    state.targetState = open
    if (state.isIdle && !open && !state.currentState) return
    val motion = updateTransition(state, label = "记录面板")
    val progress by motion.animateFloat({ tween(if (targetState) 175 else 105) }, label = "展开") {
        if (it) 1f else 0f
    }
    var entries by remember(replace) { mutableStateOf(history.read(replace)) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    val density = LocalDensity.current
    var room by remember { mutableStateOf(260.dp) }
    Spacer(Modifier.size(1.dp).onGloballyPositioned { room = with(density) { it.positionInWindow().y.toDp() - 64.dp } })
    val position = remember {
        object : PopupPositionProvider {
            override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize,
                layoutDirection: LayoutDirection, popupContentSize: IntSize) = IntOffset(
                (anchorBounds.right - popupContentSize.width).coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0)),
                (anchorBounds.top - popupContentSize.height).coerceAtLeast(0))
        }
    }
    Popup(position, onDismissRequest = dismiss, properties = PopupProperties(focusable = true)) {
        val shape = RoundedCornerShape(12.dp)
        Surface(Modifier.padding(8.dp).width(236.dp).heightIn(max = room.coerceIn(114.dp, 260.dp))
            .graphicsLayer {
                transformOrigin = TransformOrigin(.96f, 1f)
                alpha = progress
                scaleX = .94f + .06f * progress
                scaleY = .84f + .16f * progress
                translationY = 6.dp.toPx() * (1 - progress)
            }.border(1.dp, Color(0xffe8ebf0), shape), shape = shape, color = Color.White,
            contentColor = historyInk, shadowElevation = 6.dp) {
            Column {
                Row(Modifier.fillMaxWidth().padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (replace) "替换记录" else "查找记录", fontSize = 13.sp,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Medium)
                    Text("  ${entries.size}", fontSize = 11.sp, color = historyMuted)
                    Spacer(Modifier.weight(1f))
                    Box(Modifier.size(38.dp).clickable(onClick = dismiss), contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Close, "关闭记录", Modifier.size(16.dp), tint = historyMuted)
                    }
                }
                HorizontalDivider(color = Color(0xffedf0f4))
                if (entries.isEmpty()) {
                    Text("暂无记录", Modifier.align(Alignment.CenterHorizontally).padding(vertical = 18.dp),
                        color = historyMuted, fontSize = 13.sp)
                } else {
                    LazyColumn(Modifier.weight(1f, fill = false)) {
                        items(entries, key = { it }) { value ->
                            val checked = value in selected
                            fun toggle() { selected = if (checked) selected - value else selected + value }
                            Row(Modifier.fillMaxWidth().background(if (checked) Color(0xffedf5ff) else Color.White)
                                .clickable { if (selected.isEmpty()) choose(value) else toggle() }
                                .padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(value, Modifier.weight(1f).padding(vertical = 7.dp), maxLines = 2,
                                    fontSize = 13.sp, lineHeight = 18.sp, overflow = TextOverflow.Ellipsis)
                                Box(Modifier.size(40.dp).toggleable(checked, role = Role.Checkbox) { toggle() },
                                    contentAlignment = Alignment.Center) {
                                    val box = RoundedCornerShape(5.dp)
                                    Box(Modifier.size(16.dp).background(if (checked) historyBlue else Color.White, box)
                                        .border(1.dp, if (checked) historyBlue else Color(0xffbbc4d1), box),
                                        contentAlignment = Alignment.Center) {
                                        if (checked) Icon(Icons.Default.Check, null, Modifier.size(13.dp), tint = Color.White)
                                    }
                                }
                            }
                        }
                    }
                    HorizontalDivider(color = Color(0xffedf0f4))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        val all = selected.size == entries.size
                        Text(if (all) "取消全选" else "全选", Modifier.clickable {
                            selected = if (all) emptySet() else entries.toSet()
                        }.padding(horizontal = 14.dp, vertical = 10.dp), color = historyBlue, fontSize = 12.sp)
                        Text(if (selected.isEmpty()) "删除" else "删除 (${selected.size})", Modifier.clickable(selected.isNotEmpty()) {
                            entries = entries.filterNot { it in selected }
                            history.save(replace, entries)
                            selected = emptySet()
                        }.padding(horizontal = 14.dp, vertical = 10.dp), fontSize = 12.sp,
                            color = if (selected.isEmpty()) Color(0xffa6afbb) else Color(0xffcf4046))
                    }
                }
            }
        }
    }
}

@Composable
private fun FindOptionsPopup(open: Boolean, dismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val state = remember { MutableTransitionState(false) }
    state.targetState = open
    if (!state.currentState && !state.targetState && state.isIdle) return
    val transition = updateTransition(state, label = "查找菜单")
    val progress by transition.animateFloat({ tween(if (targetState) 160 else 110) }, label = "展开") {
        if (it) 1f else 0f
    }
    val gap = with(androidx.compose.ui.platform.LocalDensity.current) { 6.dp.roundToPx() }
    val position = remember(gap) {
        object : PopupPositionProvider {
            override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize,
                layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
                val x = if (layoutDirection == LayoutDirection.Ltr) anchorBounds.right - popupContentSize.width
                    else anchorBounds.left
                return IntOffset(x.coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0)),
                    (anchorBounds.top - popupContentSize.height - gap).coerceAtLeast(0))
            }
        }
    }
    Popup(popupPositionProvider = position, onDismissRequest = dismiss, properties = PopupProperties(focusable = true)) {
        val layoutDirection = androidx.compose.ui.platform.LocalLayoutDirection.current
        Surface(modifier = Modifier.padding(horizontal = 6.dp).width(154.dp).graphicsLayer {
            transformOrigin = TransformOrigin(if (layoutDirection == LayoutDirection.Ltr) .9f else .1f, 1f)
            alpha = progress
            scaleX = .92f + .08f * progress
            scaleY = .84f + .16f * progress
            translationY = gap * (1f - progress)
        }, shape = RoundedCornerShape(4.dp), color = SunColors.Surface1, shadowElevation = 5.dp) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 4.dp), content = content)
        }
    }
}
