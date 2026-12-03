package com.suibian.sunfile.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 界面模板（Skin）。
 *
 * 早期版本把行高、圆角、字号直接写死在各页面里，想换一种观感必须逐处改数字。
 * 这里把一整套视觉决策收拢成数据：形状、密度、字号、分割线、按压反馈、
 * 层级表达、图标着色，全部由模板给出；页面只读模板，不再自己决定像素。
 *
 * 2.2.0 起「界面模板」设置项已移除，只保留唯一一套蓝系模板 [Skins.Blue]，
 * 旧版本存下来的 skin_id 会被 [Skins.byId] 静默归一化，不会再出现误配色。
 */

/** 列表行之间的分割方式 */
enum class DividerMode(val label: String, val desc: String) {
    NONE("无", "靠留白与层级区分，行与行不画线"),
    EDGE("通栏", "细线从屏幕左缘贯到右缘"),
    INSET("内缩", "细线从文字左缘起，让图标列保持干净")
}

/** 按下时的反馈 */
enum class PressMode(val label: String, val desc: String) {
    RIPPLE("水波纹", "Material 默认扩散"),
    TINT("高亮", "整行纯色压暗，无扩散"),
    SCALE("缩放", "整行轻微回弹")
}

/** 层级怎么表达 */
enum class SurfaceMode(val label: String, val desc: String) {
    FLAT("扁平", "无色差无阴影，只靠分割线"),
    LAYERED("层级", "相邻面 1%–3% 明度差，浮层自带光影"),
    CARD("卡片", "内容装进圆角卡片，卡片之间留缝")
}

/** 文件图标的着色 */
enum class IconTintMode(val label: String, val desc: String) {
    MONO("单色", "全部同色，最克制"),
    TYPE("分类型", "文件夹蓝、文件灰、安装包绿")
}

@Immutable
data class SkinSpec(
    val id: String,
    val name: String,
    val note: String,

    // ---- 形状 ----
    val dialog: RoundedCornerShape,
    val small: RoundedCornerShape,
    val medium: RoundedCornerShape,
    val large: RoundedCornerShape,
    val sheet: RoundedCornerShape,
    val tile: RoundedCornerShape,
    val pill: RoundedCornerShape,

    // ---- 密度 ----
    val barHeight: Dp,
    val bottomHeight: Dp,
    val rowHeight: Dp,
    val rowIcon: Dp,
    val rowGutter: Dp,

    // ---- 字号 ----
    val title: TextUnit,
    val barMeta: TextUnit,
    val nameSize: TextUnit,
    val meta: TextUnit,

    // ---- 表达 ----
    val divider: DividerMode,
    val press: PressMode,
    val surface: SurfaceMode,
    val iconTint: IconTintMode,
    val nameWeight: FontWeight,
    val letterGap: TextUnit,
    val metaMono: Boolean,
    /** 选中行左侧的强调竖条 */
    val selectionBar: Boolean,
    /** 使用半透明色板（壁纸从面板底下透出） */
    val anime: Boolean = true
)

object Skins {

    /**
     * 蓝系工具界面（唯一模板）：高密度、白面板、内缩细线。
     * 54dp 行高配合 30dp 图标，半栏宽度下依然能看清文件名与元信息。
     */
    val Blue = SkinSpec(
        id = "blue",
        name = "蓝系",
        note = "蓝字 · 白面板 · 内缩细线",
        dialog = RoundedCornerShape(20.dp),
        small = RoundedCornerShape(12.dp),
        medium = RoundedCornerShape(18.dp),
        large = RoundedCornerShape(26.dp),
        sheet = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        tile = RoundedCornerShape(18.dp),
        pill = RoundedCornerShape(50),
        barHeight = 54.dp,
        bottomHeight = 56.dp,
        rowHeight = 54.dp,
        rowIcon = 30.dp,
        rowGutter = 14.dp,
        title = 17.sp,
        barMeta = 10.5.sp,
        nameSize = 14.5.sp,
        meta = 10.sp,
        divider = DividerMode.INSET,
        press = PressMode.TINT,
        surface = SurfaceMode.CARD,
        iconTint = IconTintMode.TYPE,
        nameWeight = FontWeight.Medium,
        letterGap = 0.15.sp,
        metaMono = false,
        selectionBar = false,
        anime = true
    )

    /** 兼容旧代码里的 `Skins.Anime` 引用 */
    val Anime = Blue

    val all: List<SkinSpec> = listOf(Blue)

    /** 旧版本存下来的 classic / slate / paper / soft 一律归一到蓝系 */
    fun byId(id: String?): SkinSpec = Blue
}
