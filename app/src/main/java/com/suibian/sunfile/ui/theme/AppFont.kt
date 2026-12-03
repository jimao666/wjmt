package com.suibian.sunfile.ui.theme

import android.content.Context
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import com.suibian.sunfile.data.Fonts
import java.io.File

/**
 * 全局字体解析结果。
 *
 * 只做一件事：把「系统 / 内置 / 已导入」三种选择统一解析成 Compose 的
 * [FontFamily]，并把结果缓存下来 —— 字体解析要走 native，重复构造会拖慢首帧。
 */
object AppFont {

    const val SYSTEM = "SYSTEM"
    const val BUILTIN = "BUILTIN"
    const val CUSTOM = "CUSTOM"

    /** null 表示使用系统字体 */
    val current: MutableState<FontFamily?> = mutableStateOf(null)

    /** 上一次解析的入参，避免每次重组都重新解析 */
    private var loadedKey: String? = null

    /** 按偏好解析字体：mode 为 SYSTEM / BUILTIN / CUSTOM，path 只在 CUSTOM 时有意义 */
    fun load(context: Context, mode: String?, path: String?) {
        val m = mode?.uppercase().orEmpty().ifBlank { SYSTEM }
        val key = "$m|${path.orEmpty()}"
        if (key == loadedKey) return
        loadedKey = key
        current.value = when (m) {
            BUILTIN -> builtinFamily(context)
            CUSTOM -> fileFamily(path)
            else -> null
        }
    }

    /** 内置字体直接从 assets 读，不落地、不占用户存储 */
    private fun builtinFamily(context: Context): FontFamily? = runCatching {
        val spec = Fonts.builtin() ?: return@runCatching null
        FontFamily(Font(spec.asset, context.assets))
    }.getOrNull()

    private fun fileFamily(path: String?): FontFamily? {
        val p = path?.takeIf { it.isNotBlank() } ?: return null
        val file = File(p)
        if (!file.isFile || file.length() < 2048) return null
        return runCatching { FontFamily(Font(file)) }.getOrNull()
    }

    fun reset() {
        loadedKey = null
        current.value = null
    }
}
