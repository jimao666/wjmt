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
    /** 已经换算成 dp 的模糊半径 */
    blurDp: Int,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val dark = SunColors.dark
    val state by Backdrop.state.collectAsStateWithLifecycle()

    androidx.compose.runtime.LaunchedEffect(source, bust) {
        if (source.isBlank()) Backdrop.clear() else Backdrop.load(context, source, bust)
    }

    Box(modifier.fillMaxSize()) {
        val bmp = state.bitmap
        // 有真图就不再画程序化底图：省一层全屏 Canvas，滚动时更顺
        if (bmp == null) AnimeBackdropArt(dark = dark)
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

        /*
         * 蒙版层：壁纸与页面元素之间的唯一一层。
         *
         * 它只做一件事 —— 把壁纸压到「能看清字、又能看出图」的中间调。
         * 白天是一层冷雾，夜里是一层深蓝；切换日夜时**只换这一个颜色**，
         * 壁纸本身不重绘，也不会闪。用户不再需要手动调蒙版浓度。
         */
        val veil by animateColorAsState(
            targetValue = if (dark) {
                Color(0xFF04101C).copy(alpha = 0.44f)
            } else {
                Color(0xFFF3F8FE).copy(alpha = 0.22f)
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
    // 底图跟着配色族走：换「石青 / 纳美」时连没有壁纸的空状态也一起换气质
    val accent = SunColors.Accent
    val neon = SunColors.Neon
    val base = SunColors.Bg
    val ink = SunColors.TextPrimary

    Canvas(modifier.fillMaxSize()) {
        if (dark) {
            drawRect(
                Brush.linearGradient(
                    listOf(
                        blend(base, ink, 0.05f),
                        blend(base, accent, 0.14f),
                        base
                    ),
                    start = Offset(0f, 0f),
                    end = Offset(size.width, size.height)
                )
            )
            glow(Offset(size.width * 0.86f, size.height * 0.10f), size.minDimension * 0.62f, accent, 0.30f)
            glow(Offset(size.width * 0.08f, size.height * 0.78f), size.minDimension * 0.55f, neon, 0.18f)
            glow(Offset(size.width * 0.55f, size.height * 0.96f), size.minDimension * 0.40f, neon, 0.10f)
        } else {
            drawRect(
                Brush.linearGradient(
                    listOf(
                        Color.White,
                        blend(Color.White, accent, 0.06f),
                        blend(Color.White, neon, 0.10f)
                    ),
                    start = Offset(0f, 0f),
                    end = Offset(size.width, size.height)
                )
            )
            glow(Offset(size.width * 0.88f, size.height * 0.08f), size.minDimension * 0.66f, accent, 0.22f)
            glow(Offset(size.width * 0.06f, size.height * 0.82f), size.minDimension * 0.58f, neon, 0.16f)
        }

        // 斜网格：极淡的一层，让整块底有「网点纸」的质感
        val step = if (dark) 34.dp.toPx() else 40.dp.toPx()
        val line = if (dark) accent.copy(alpha = 0.10f) else accent.copy(alpha = 0.07f)
        var x = -size.height
        while (x < size.width) {
            drawLine(line, Offset(x, 0f), Offset(x + size.height, size.height), 0.8.dp.toPx())
            x += step
        }

        stars.forEach { star ->
            val r = star.size * density
            drawCircle(
                color = if (dark) neon.copy(alpha = star.alpha * 0.85f)
                else accent.copy(alpha = star.alpha * 0.45f),
                radius = r,
                center = Offset(star.x * size.width, star.y * size.height)
            )
            // 少数几颗带十字星芒，二次元的「闪」
            if (star.cross) {
                val len = r * 3.2f
                val cross = if (dark) Color.White.copy(alpha = star.alpha * 0.6f)
                else accent.copy(alpha = star.alpha * 0.35f)
                drawLine(
                    color = cross,
                    start = Offset(star.x * size.width - len, star.y * size.height),
                    end = Offset(star.x * size.width + len, star.y * size.height),
                    strokeWidth = 0.7.dp.toPx()
                )
                drawLine(
                    color = cross,
                    start = Offset(star.x * size.width, star.y * size.height - len),
                    end = Offset(star.x * size.width, star.y * size.height + len),
                    strokeWidth = 0.7.dp.toPx()
                )
            }
        }
    }
}

/** 把 b 以 t 的比例混进 a（Compose 没有内置的线性混合） */
private fun blend(a: Color, b: Color, t: Float): Color {
    val k = t.coerceIn(0f, 1f)
    return Color(
        red = a.red + (b.red - a.red) * k,
        green = a.green + (b.green - a.green) * k,
        blue = a.blue + (b.blue - a.blue) * k,
        alpha = a.alpha + (b.alpha - a.alpha) * k
    )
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

/**
 * 壁纸模糊：界面上是 1–100 的百分比，这里换成真正的高斯半径。
 *
 * 用 1.8 次幂的缓入曲线：前段几乎不动（10% 只有 0.4dp），
 * 到 100% 才 20dp。这样拖动数值时是「慢慢起雾」，不会一档就糊成一片。
 */
object BackdropStrength {
    fun blurDp(percent: Int): Int {
        val v = percent.coerceIn(0, 100) / 100f
        return Math.round(Math.pow(v.toDouble(), 1.8) * 20.0).toInt()
    }
}

/** 模糊半径 0 时完全不碰绘制层，避免无谓的离屏渲染 */
@Suppress("unused")
private fun Modifier.softBlur(radius: Dp): Modifier =
    if (radius.value <= 0f || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) this
    else this.blur(radius)
