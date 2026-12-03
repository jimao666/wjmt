package com.suibian.sunfile.ui

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.suibian.sunfile.data.Backdrop
import com.suibian.sunfile.ui.theme.Motion
import com.suibian.sunfile.ui.theme.SunColors
import kotlin.math.abs
import kotlin.math.sin

/**
 * 全局壁纸层 + 蒙版层，铺在所有页面之下。
 *
 * 结构固定为三层：壁纸 → 蒙版 → 页面主体。
 * 蒙版是这里唯一和主题联动的颜色：白天完全透明（壁纸原样透上来），
 * 黑夜压成暗色（保证深色界面的文字对比度）。切换日夜时只有这一层在动，
 * 壁纸本身不重绘，也不会闪一下。
 *
 * 没有设置壁纸（或图还没到、加载失败）时，用 [AnimeBackdropArt] 画一张
 * 程序化的二次元底图：斜向渐变 + 两团柔光 + 细网格 + 星点。它不占体积，
 * 也不会因为网络问题变成一块死板的纯色。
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
        AnimeBackdropArt(dark = dark)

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
                Color(0xFF050A14).copy(alpha = (nightAlpha / 100f).coerceIn(0f, 0.92f))
            } else {
                Color.Transparent
            },
            animationSpec = tween(Motion.Slow, easing = Motion.EaseInOut),
            label = "backdropVeil"
        )
        Box(Modifier.fillMaxSize().background(veil))
    }
}

/**
 * 程序化底图：不依赖任何图片资源，永远能画出来。
 *
 * 形态是「二次元海报」的常见构成 —— 左上到右下的双色渐变打底，右上与左下
 * 各一团柔光（青 / 品红），叠一层极淡的斜网格，再撒一层大小不一的星点。
 * 深色下光斑更亮、星点更多；浅色下几乎只剩一层干净的纸面。
 */
@Composable
fun AnimeBackdropArt(dark: Boolean, modifier: Modifier = Modifier) {
    // 星点是随机的，但必须每次重组都一致，否则会「闪」
    val stars = remember(dark) { makeStars(if (dark) 46 else 22) }

    Canvas(modifier.fillMaxSize()) {
        if (dark) {
            drawRect(
                Brush.linearGradient(
                    listOf(Color(0xFF0B1226), Color(0xFF101B33), Color(0xFF080D1A)),
                    start = Offset(0f, 0f),
                    end = Offset(size.width, size.height)
                )
            )
            glow(
                Offset(size.width * 0.86f, size.height * 0.10f),
                size.minDimension * 0.62f,
                Color(0xFF3D6BFF),
                0.34f
            )
            glow(
                Offset(size.width * 0.08f, size.height * 0.78f),
                size.minDimension * 0.55f,
                Color(0xFF7A4DFF),
                0.24f
            )
            glow(
                Offset(size.width * 0.55f, size.height * 0.95f),
                size.minDimension * 0.40f,
                Color(0xFF00C2FF),
                0.14f
            )
        } else {
            drawRect(
                Brush.linearGradient(
                    listOf(Color(0xFFF2F7FF), Color(0xFFEAF1FF), Color(0xFFF7F4FF)),
                    start = Offset(0f, 0f),
                    end = Offset(size.width, size.height)
                )
            )
            glow(
                Offset(size.width * 0.88f, size.height * 0.08f),
                size.minDimension * 0.66f,
                Color(0xFF9EC5FF),
                0.55f
            )
            glow(
                Offset(size.width * 0.06f, size.height * 0.82f),
                size.minDimension * 0.58f,
                Color(0xFFD3C0FF),
                0.42f
            )
        }

        // 斜网格：极淡的一层，让整块底有「网点纸」的质感
        val step = if (dark) 34.dp.toPx() else 40.dp.toPx()
        val line = if (dark) Color(0x14A9C8FF) else Color(0x0F3A6BD6)
        var x = -size.height
        while (x < size.width) {
            drawLine(line, Offset(x, 0f), Offset(x + size.height, size.height), 0.8.dp.toPx())
            x += step
        }

        stars.forEach { star ->
            val r = star.size * density
            drawCircle(
                color = if (dark) Color(0xFFBFD8FF).copy(alpha = star.alpha)
                else Color(0xFF6E9BE8).copy(alpha = star.alpha * 0.55f),
                radius = r,
                center = Offset(star.x * size.width, star.y * size.height)
            )
            // 少数几颗带十字星芒，二次元的「闪」
            if (star.cross) {
                val len = r * 3.2f
                drawLine(
                    color = Color(0xFFE6F1FF).copy(alpha = star.alpha * 0.7f),
                    start = Offset(star.x * size.width - len, star.y * size.height),
                    end = Offset(star.x * size.width + len, star.y * size.height),
                    strokeWidth = 0.7.dp.toPx()
                )
                drawLine(
                    color = Color(0xFFE6F1FF).copy(alpha = star.alpha * 0.7f),
                    start = Offset(star.x * size.width, star.y * size.height - len),
                    end = Offset(star.x * size.width, star.y * size.height + len),
                    strokeWidth = 0.7.dp.toPx()
                )
            }
        }
    }
}

private fun DrawScope.glow(center: Offset, radius: Float, color: Color, alpha: Float) {
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(color.copy(alpha = alpha), color.copy(alpha = 0f)),
            center = center,
            radius = radius
        ),
        radius = radius,
        center = center
    )
}

private class Star(
    val x: Float,
    val y: Float,
    val size: Float,
    val alpha: Float,
    val cross: Boolean
)

/** 用固定种子生成一张星图，保证同一模式下每次绘制完全一致 */
private fun makeStars(count: Int): List<Star> {
    var seed = if (count > 30) 20240517L else 778899L
    fun next(): Float {
        seed = (seed * 6364136223846793005L + 1442695040888963407L) and Long.MAX_VALUE
        return ((seed ushr 11).toDouble() / (1L shl 53).toDouble()).toFloat()
    }
    return List(count) {
        val x = next()
        val y = next()
        val r = 0.6f + abs(sin(next() * 6.28f)) * 1.4f
        Star(
            x = x,
            y = y,
            size = r,
            alpha = 0.25f + next() * 0.55f,
            cross = next() > 0.82f
        )
    }
}

/** 模糊半径 0 时完全不碰绘制层，避免无谓的离屏渲染 */
@Suppress("unused")
private fun Modifier.softBlur(radius: Dp): Modifier =
    if (radius.value <= 0f || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) this
    else this.blur(radius)
