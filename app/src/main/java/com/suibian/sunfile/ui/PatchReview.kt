package com.suibian.sunfile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun PatchReview(title: String, before: String, after: String, dismiss: () -> Unit, apply: (String) -> Unit) {
    var review by remember(before, after) { mutableStateOf<PatchReviewState?>(null) }
    LaunchedEffect(before, after) {
        review = withContext(Dispatchers.Default) { PatchReviewState.create(before, after) }
    }
    val state = review
    var selectionVersion by remember(before, after) { mutableIntStateOf(0) }
    val selected = remember(state, selectionVersion) { state?.selectedIndices.orEmpty() }
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth(.96f).fillMaxHeight(.84f), shape = MaterialTheme.shapes.large) {
            Column(Modifier.padding(14.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text("先勾选要接受的变更。应用后仍需手动保存。", fontSize = 12.sp)
                val changes = state?.changes.orEmpty()
                if (changes.isEmpty()) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text(state?.emptyMessage ?: "正在对比…")
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = {
                            state?.toggleAll()
                            selectionVersion++
                        }) { Text(if (selected.size == changes.size) "取消全选" else "全选") }
                        Text("${selected.size} / ${changes.size} 处", fontSize = 12.sp)
                    }
                    LazyColumn(Modifier.weight(1f)) {
                        itemsIndexed(changes) { i, change ->
                            fun toggle() { state?.toggle(i); selectionVersion++ }
                            Row(Modifier.fillMaxWidth().clickable { toggle() }, verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(i in selected, { toggle() })
                                Text("原文第 ${change.line} 行", fontSize = 13.sp)
                            }
                            for ((sign, value) in listOf("−" to change.removed, "+" to change.inserted)) {
                                if (value.isEmpty()) continue
                                val bg = if (sign == "+") Color(0xffe2f6ea) else Color(0xffffe8e5)
                                val fg = if (sign == "+") Color(0xff145338) else Color(0xff812e21)
                                val display = if (value.endsWith('\n')) value.dropLast(1) else "$value  ⟨无换行⟩"
                                Text("$sign  ${display.take(3000)}" + if (display.length > 3000) "…（仅展示前 3000 字符）" else "",
                                    Modifier.fillMaxWidth().background(bg).padding(8.dp), color = fg,
                                    fontSize = 12.sp, lineHeight = 17.sp, fontFamily = FontFamily.Monospace)
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = dismiss) { Text("取消") }
                    Button(enabled = state?.canApply == true, onClick = { state?.appliedText()?.let(apply) }) { Text("应用所选") }
                }
            }
        }
    }
}
