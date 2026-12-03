package com.suibian.sunfile.ui.theme

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import java.io.File

/**
 * 全局字体解析结果。
 *
 * 只做一件事：把一个字体文件变成 Compose 的 [FontFamily]，
 * 并把结果缓存下来 —— 字体解析要走 native，重复构造会拖慢首帧。
 */
object AppFont {

    /** null 表示使用系统字体 */
    val current: MutableState<FontFamily?> = mutableStateOf(null)

    private var loadedPath: String? = null

    /** 从文件路径解析字体；路径为空白时表示回退系统字体 */
    fun load(path: String?) {
        val p = path?.takeIf { it.isNotBlank() }
        if (p == loadedPath) return
        loadedPath = p
        if (p == null) {
            current.value = null
            return
        }
        val file = File(p)
        if (!file.isFile || file.length() < 2048) {
            current.value = null
            return
        }
        current.value = runCatching {
            FontFamily(Font(file))
        }.getOrNull()
    }

    fun reset() {
        loadedPath = null
        current.value = null
    }
}
