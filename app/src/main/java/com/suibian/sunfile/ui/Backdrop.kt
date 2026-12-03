package com.suibian.sunfile.ui

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.suibian.sunfile.data.Backdrop
import com.suibian.sunfile.ui.theme.Motion
import com.suibian.sunfile.ui.theme.SunColors

/**
 * 全局壁纸层 + 蒙版层，铺在所有页面之下。
 *
 * 结构固定为三层：壁纸 → 蒙版 → 页面主体。
 * 蒙版是这里唯一和主题联动的颜色：白天完全透明（壁纸原样透上来），
 * 黑夜压成暗黑（保证深色界面的文字对比度）。切换日夜时只有这一层在动，
 * 壁纸本身不重绘，也不会闪一下。
 */
@Composable
fun AppBackdrop(
    source: String,
    bust: Long,
    blurDp: Int,
    modifier: Modifier = Modifier,
    /** 夜晚蒙版浓度，0–100；白天恒为全透明 */
    nightAlpha: Int = 62
) {
    val context = LocalContext.current
    val dark = SunColors.dark
    val state by Backdrop.state.collectAsStateWithLifecycle()

    androidx.compose.runtime.LaunchedEffect(source, bust) {
        if (source.isBlank()) Backdrop.clear() else Backdrop.load(context, source, bust)
    }

    Box(modifier.fillMaxSize()) {
        // 没有图、或图还没到时的兜底：同一支蓝的低饱和渐变，不用粉色系
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    if (dark) {
                        Brush.linearGradient(
                            listOf(Color(0xFF0B1526), Color(0xFF10203A), Color(0xFF0A1220))
                        )
                    } else {
                        Brush.linearGradient(
                            listOf(Color(0xFFEAF2FF), Color(0xFFF6FAFF), Color(0xFFE4EFFF))
                        )
                    }
                )
        )

        val bmp = state.bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        // Android 12 起高斯模糊走 RenderEffect，成本可接受；
                        // 更早的版本没有这个能力，压不透明度让壁纸退成雾面
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            Modifier.blur(blurDp.dp)
                        } else {
                            Modifier.alpha(0.45f)
                        }
                    )
            )
        }

        // 蒙版：唯一随日夜变化的层。白天透明，黑夜暗黑，中间走 380ms 渐变
        val veil by animateColorAsState(
            targetValue = if (dark) {
                Color.Black.copy(alpha = (nightAlpha / 100f).coerceIn(0f, 0.92f))
            } else {
                Color.Transparent
            },
            animationSpec = tween(Motion.Slow, easing = Motion.EaseInOut),
            label = "backdropVeil"
        )
        Box(Modifier.fillMaxSize().background(veil))
    }
}

/** 模糊半径 0 时完全不碰绘制层，避免无谓的离屏渲染 */
@Suppress("unused")
private fun Modifier.softBlur(radius: Dp): Modifier =
    if (radius.value <= 0f || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) this
    else this.blur(radius)
