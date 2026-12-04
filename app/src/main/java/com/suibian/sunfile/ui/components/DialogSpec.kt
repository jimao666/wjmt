package com.suibian.sunfile.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.graphicsLayer
import com.suibian.sunfile.ui.theme.Motion
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.suibian.sunfile.ui.theme.SunColors

/**
 * 全应用弹窗的统一尺度。
 *
 * 以前每个弹窗各写一个 0.90 / 0.92 / 0.94，并把高度上限散落在各处，
 * 同一个界面里点开两个弹窗宽度会跳一格。这里定一份规格，所有卡片弹窗共用：
 * 宽度 92%（大屏封顶 440dp）、高度上限 560dp、圆角 22dp。
 */
object DialogSpec {
    const val WidthFraction = 0.92f
    val MaxWidth = 440.dp
    val MaxHeight = 560.dp
    val Radius = 22.dp
}

fun Modifier.sunDialogFrame(): Modifier =
    this.fillMaxWidth(DialogSpec.WidthFraction)
        .widthIn(max = DialogSpec.MaxWidth)
        .heightIn(max = DialogSpec.MaxHeight)

/**
 * 居中弹窗的统一外壳。
 *
 * 早先这些面板是从底部推上来的 bottom sheet：创建文件、收藏夹、排序……
 * 同一个应用里一半从中间弹、一半从下面弹，尺度还各不相同。这里统一成
 * 居中卡片：宽 92%（上限 440dp）、高度上限 560dp、圆角 22dp。
 */
@Composable
fun SunDialog(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        // 出现时轻微放大 + 淡入：比「啪一下出现」更像一层浮起来的纸
        var shown by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { shown = true }
        val scale by animateFloatAsState(
            targetValue = if (shown) 1f else 0.94f,
            animationSpec = tween(Motion.Base, easing = Motion.EaseOut),
            label = "dialogScale"
        )
        val alpha by animateFloatAsState(
            targetValue = if (shown) 1f else 0f,
            animationSpec = tween(Motion.Fast),
            label = "dialogAlpha"
        )
        Column(
            modifier
                .sunDialogFrame()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    this.alpha = alpha
                }
                .clip(RoundedCornerShape(DialogSpec.Radius))
                .background(SunColors.Surface4)
        ) {
            content()
        }
    }
}

/** 弹窗顶部的标题区：标题 + 可选副标题 + 关闭按钮 */
@Composable
fun SunDialogHeader(
    title: String,
    subtitle: String? = null,
    onClose: (() -> Unit)? = null
) {
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 16.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                color = SunColors.TextPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1
            )
            if (subtitle != null) {
                Text(
                    subtitle,
                    color = SunColors.TextTertiary,
                    fontSize = 10.sp,
                    maxLines = 2
                )
            }
        }
        if (onClose != null) {
            IconButton(onClick = onClose, modifier = Modifier.size(32.dp)) {
                Icon(
                    Icons.Default.Close,
                    "关闭",
                    tint = SunColors.TextTertiary,
                    modifier = Modifier.size(17.dp)
                )
            }
        }
    }
}
