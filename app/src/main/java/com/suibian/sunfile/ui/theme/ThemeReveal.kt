package com.suibian.sunfile.ui.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.hypot

/**
 * 主题切换的圆形扩散。
 *
 * 以点击的按钮为圆心，把「将要切换过去的那套主题底色」以半透明的形式向外推开：
 * 圆扫过的地方颜色被新主题染上，圆没到的地方保持原样；圆本身是渐入的透明色，
 * 所以底下的列表、图标、文字全程可见，不会出现整屏被一块实心色盖住几百毫秒的情况。
 *
 * 圆铺满整屏的那一刻才真正 [Spec.onMidpoint] 切主题，此时全覆盖 + 高不透明度，
 * 切换的接缝看不见；随后色块淡出，露出新配色。
 *
 * 这一层不消费触摸事件：动画期间用户仍然可以点列表、滑抽屉，只是视觉上多了一层过渡。
 */
object ThemeReveal {

    class Spec(
        val center: Offset,
        val color: Color,
        val onMidpoint: () -> Unit
    )

    var running by mutableStateOf<Spec?>(null)
        private set

    fun play(center: Offset, color: Color, onMidpoint: () -> Unit) {
        running = Spec(center, color, onMidpoint)
    }

    fun clear() {
        running = null
    }
}

/** 扩散层本体：只负责画，挂在页面最上层 */
@Composable
fun ThemeRevealHost() {
    val spec = ThemeReveal.running ?: return
    var size by remember { mutableStateOf(IntSize.Zero) }
    val progress = remember(spec) { Animatable(0f) }
    val fade = remember(spec) { Animatable(1f) }

    // 圆心到四角最远的距离，保证圆一定能盖住整块屏幕
    val maxRadius = remember(spec, size) {
        if (size.width == 0 || size.height == 0) {
            0f
        } else {
            val w = size.width.toFloat()
            val h = size.height.toFloat()
            val c = spec.center
            maxOf(
                hypot(c.x, c.y),
                hypot(w - c.x, c.y),
                hypot(c.x, h - c.y),
                hypot(w - c.x, h - c.y)
            )
        }
    }

    LaunchedEffect(spec, maxRadius) {
        if (maxRadius <= 0f) return@LaunchedEffect
        progress.snapTo(0f)
        fade.snapTo(1f)
        progress.animateTo(1f, tween(Motion.Reveal, easing = FastOutSlowInEasing))
        // 圆已经盖满整屏，此刻换主题用户看不到断层
        spec.onMidpoint()
        fade.animateTo(0f, tween(Motion.Fast + 120, easing = Motion.EaseIn))
        ThemeReveal.clear()
    }

    Canvas(Modifier.fillMaxSize().onSizeChanged { size = it }) {
        val p = progress.value.coerceIn(0f, 1f)
        if (p <= 0f) return@Canvas
        // 半径按缓出走，前半段推得快、末尾收到边上，手感更像「灯被点亮」
        val r = maxRadius * (1f - (1f - p) * (1f - p))
        // 不透明度跟着走：圆小的时候几乎透明，铺满时才接近实色
        val a = (p * p * 0.94f) * fade.value
        if (a > 0.001f) {
            // 圆内不是一块死色：中心略淡、边缘略浓，像光从按钮处漫开
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        spec.color.copy(alpha = a * 0.82f),
                        spec.color.copy(alpha = a)
                    ),
                    center = spec.center,
                    radius = r.coerceAtLeast(1f)
                ),
                radius = r,
                center = spec.center
            )
            // 推进中的边缘留一道极细的高光，扩散方向一眼可见
            if (p < 0.995f) {
                drawCircle(
                    color = Color(0xFF9CC6FF).copy(alpha = 0.45f * (1f - p) * fade.value),
                    radius = r,
                    center = spec.center,
                    style = Stroke(width = 1.4.dp.toPx())
                )
            }
        }
    }
}
