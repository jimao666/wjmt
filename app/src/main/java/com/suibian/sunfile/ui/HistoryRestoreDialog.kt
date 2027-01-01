package com.suibian.sunfile.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.suibian.sunfile.data.HistoryStore
import com.suibian.sunfile.ui.components.SunAlertDialog
import com.suibian.sunfile.ui.theme.SunColors
import com.suibian.sunfile.ui.theme.SunShapes

@Composable
internal fun HistoryRestoreDialog(preview: HistoryStore.RestorePreview, restoring: Boolean, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    SunAlertDialog(
        onDismissRequest = { if (!restoring) onDismiss() },
        containerColor = SunColors.Surface4,
        shape = SunShapes.Dialog,
        title = { Text("恢复磁盘文件？", color = SunColors.Danger) },
        text = {
            Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
                HistoryRestoreExcerpt("当前磁盘文本", preview.currentText)
                Spacer(Modifier.height(8.dp))
                HistoryRestoreExcerpt("所选历史版本", preview.historicalText)
                Spacer(Modifier.height(8.dp))
                Text("有变化时将先创建恢复前快照。若文件或历史版本在预览后发生变化，则不会覆盖。", color = SunColors.Warning, fontSize = 11.sp)
            }
        },
        confirmButton = { TextButton(enabled = !restoring, onClick = onConfirm) { Text(if (restoring) "恢复中…" else "确认覆盖磁盘", color = SunColors.Danger) } },
        dismissButton = { TextButton(enabled = !restoring, onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
private fun HistoryRestoreExcerpt(title: String, content: String) {
    val maxLength = 3000
    Text(if (content.length > maxLength) "$title（仅显示开头）" else title, color = SunColors.TextPrimary)
    Text(if (content.isEmpty()) "（空内容）" else content.take(maxLength),
        color = SunColors.TextSecondary, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
}
