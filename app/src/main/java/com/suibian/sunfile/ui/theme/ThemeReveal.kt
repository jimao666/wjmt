package com.suibian.sunfile.ui.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import kotlin.math.hypot

/**
 * 主题切换的圆形扩散。
 *
 * 以点击的按钮为圆心，新主题的底色铺满整屏；铺满的那一刻才真正换主题，
 * 随后这层色块淡出，露出新配色 —— 比直接换色不容易「闪一下」。
 *
 * 状态放在单例里，是因为按钮在侧边栏深处，而扩散层必须画在所有内容
 * （包括抽屉、面板、查看器）之上，两者跨了很远的层级。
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
    val radius = remember(spec) { Animatable(0f) }
    val alpha = remember(spec) { Animatable(1f) }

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
        radius.snapTo(0f)
        alpha.snapTo(1f)
        radius.animateTo(maxRadius, tween(Motion.Reveal, easing = Motion.EaseOut))
        // 圆已经盖满整屏，此刻换主题用户看不到断层
        spec.onMidpoint()
        alpha.animateTo(0f, tween(Motion.Fast + 90, easing = Motion.EaseIn))
        ThemeReveal.clear()
    }

    Canvas(
        Modifier
            .fillMaxSize()
            .onSizeChanged { size = it }
            // 吃掉触摸，避免扩散期间点穿到底下的列表
            .pointerInput(Unit) { detectTapGestures { } }
    ) {
        val r = radius.value
        if (r > 0f) {
            drawCircle(color = spec.color, radius = r, center = spec.center, alpha = alpha.value)
        }
    }
}
