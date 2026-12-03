package com.suibian.sunfile.ui.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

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
