package com.suibian.sunfile.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 主题模式：跟随系统 / 常亮 / 常暗 */
enum class ThemeMode(val label: String) {
    SYSTEM("跟随系统"),
    LIGHT("白天"),
    DARK("黑夜");

    fun isDark(systemDark: Boolean): Boolean = when (this) {
        SYSTEM -> systemDark
        LIGHT -> false
        DARK -> true
    }
}

/**
 * 一套完整色板 —— 全站只有一个色相在说话。
 *
 * 层级靠 1%–4% 的明度差建立，不靠描边；蓝只出现在文件名、选中态、
 * 进度与可点击的入口，其余一律用冷中性灰蓝，保证长时间扫读不疲劳。
 *
 * 2.5.0 起色板由「配色族」（[PaletteFamily]）给出，每一族都取自主流配色站
 * 的五色卡：石青来自敦煌矿物颜料（#0D47A1 → #E3F2FD），纳美来自《阿凡达》
 * 的生物荧光蓝（#0D2C54 → #C8F4F9）。族内再拆亮/暗两套，字段完全一致，
 * 页面只认 [SunColors]，换族时不需要改任何一处绘制代码。
 */
@Immutable
data class SunPalette(
    val dark: Boolean,
    val Bg: Color,
    val Surface1: Color,
    val Surface2: Color,
    val Surface3: Color,
    val Surface4: Color,
    val Hairline: Color,
    val TextPrimary: Color,
    val TextSecondary: Color,
    val TextTertiary: Color,
    val Accent: Color,
    val AccentSoft: Color,
    val AccentLine: Color,
    val Folder: Color,
    val File: Color,
    val Danger: Color,
    val Success: Color,
    val Warning: Color,
    val Scrim: Color,
    // 语法高亮
    val CodeKeyword: Color,
    val CodeString: Color,
    val CodeComment: Color,
    val CodeNumber: Color,
    val CodeAnnotation: Color,
    val CodeTag: Color,
    /** 顶部导航栏底色：所有页面共用这一个入口，保证「栏」永远同色 */
    val TopBar: Color = Bg,
    /** 顶栏前景 */
    val OnTopBar: Color = TextPrimary,
    val OnTopBarMuted: Color = TextSecondary,
    /** 双栏之间的分割线 */
    val PaneDivider: Color = Hairline,
    /** 顶栏渐变起点/终点：两者相同则画成纯色 */
    val TopBarGradientStart: Color = TopBar,
    val TopBarGradientEnd: Color = TopBar,

    // ---- 语义色 ----
    /** 选中底：多选、当前项 */
    val Selected: Color = AccentSoft,
    /** 悬停/按下底：列表行的过渡态 */
    val Hover: Color = Surface3,
    /** 星标黄：收藏、星标 */
    val Star: Color = Color(0xFFFFC94D),
    /** 点缀色：与主蓝同族，避免出现第二种色相 */
    val AccentPink: Color = Accent,
    /** 次级蓝：进度渐变终点、深色下的微光 */
    val Neon: Color = Color(0xFF4FC3FF),
    /** 发光色。浅色模式下为全透明 */
    val Glow: Color = Color(0x00000000),
    /** 成功色的文字版 */
    val SuccessText: Color = Success,
    /** 文件名：列表、搜索结果、查看器标题统一用这一支蓝 */
    val FileName: Color = Accent,
    /** 文件元信息（时间、大小）：比文件名浅一档，形成主次 */
    val FileMeta: Color = TextSecondary,
    /** 悬浮工具栏的投影色 */
    val BarShadow: Color = Color(0x33000000),
    /** 壁纸是否正在显示：为真时各面板会主动让出透明度 */
    val wallpaper: Boolean = false
)

// ======================= 石青 · 敦煌矿物蓝（Mineral Blue） =======================
// 取自敦煌壁画的石青颜料：主色 #0D47A1 压得住大面积留白，浅蓝 #BBDEFB /
// #E3F2FD 只做纸面与选中，整族没有第二个色相。
// 深色版把 #0D47A1 往深海压，同时把强调蓝提亮到 #4F97E8，深底上才不「发脏」。

private val MineralDark = SunPalette(
    dark = true,
    Bg = Color(0xF0081A2E),
    Surface1 = Color(0xFF0D2440),
    Surface2 = Color(0xFF0A1C31),
    Surface3 = Color(0xFF14304F),
    Surface4 = Color(0xFF1B3C61),
    Hairline = Color(0x2A6FA8E0),
    TextPrimary = Color(0xFFEAF2FF),
    TextSecondary = Color(0xFFA9BFD8),
    TextTertiary = Color(0xFF7C94B0),
    Accent = Color(0xFF4F97E8),
    AccentSoft = Color(0x2E4F97E8),
    AccentLine = Color(0x6E8CBBEC),
    Folder = Color(0xFF7FBDFF),
    File = Color(0xFF93A7C0),
    Danger = Color(0xFFFF6B6B),
    Success = Color(0xFF34D399),
    Warning = Color(0xFFFFC24D),
    Scrim = Color(0xCC030D1A),
    CodeKeyword = Color(0xFF82B8FF),
    CodeString = Color(0xFF5FE3B0),
    CodeComment = Color(0xFF6B7F98),
    CodeNumber = Color(0xFFFFC24D),
    CodeAnnotation = Color(0xFF4FD8FF),
    CodeTag = Color(0xFF9FB4FF),
    TopBar = Color(0xFF04101F),
    OnTopBar = Color(0xFFEDF4FF),
    OnTopBarMuted = Color(0xFF93A6C2),
    PaneDivider = Color(0xFF04101F),
    TopBarGradientStart = Color(0xFF123456),
    TopBarGradientEnd = Color(0xFF04101F),
    Selected = Color(0x3D4F97E8),
    Hover = Color(0xFF14304F),
    Star = Color(0xFFFFD166),
    AccentPink = Color(0xFF4F97E8),
    Neon = Color(0xFF63B4F0),
    Glow = Color(0x3D4F97E8),
    SuccessText = Color(0xFF34D399),
    FileName = Color(0xFF9CCBFF),
    FileMeta = Color(0xFF8FB2D8),
    BarShadow = Color(0x80000000)
)

private val MineralLight = SunPalette(
    dark = false,
    Bg = Color(0xF0F2F8FD),
    Surface1 = Color(0xFFFDFEFF),
    Surface2 = Color(0xFFF6FAFE),
    Surface3 = Color(0xFFE6F0FA),
    Surface4 = Color(0xFFFFFFFF),
    Hairline = Color(0xFFD5E5F4),
    TextPrimary = Color(0xFF0E2038),
    TextSecondary = Color(0xFF506880),
    TextTertiary = Color(0xFF6A8098),
    Accent = Color(0xFF1565C0),
    AccentSoft = Color(0xFFE0ECFA),
    AccentLine = Color(0xFFAECBEA),
    Folder = Color(0xFF0D47A1),
    File = Color(0xFF74879D),
    Danger = Color(0xFFC62828),
    Success = Color(0xFF167A4C),
    Warning = Color(0xFF9A5B00),
    Scrim = Color(0x66081220),
    CodeKeyword = Color(0xFF0D47A1),
    CodeString = Color(0xFF0E6B4F),
    CodeComment = Color(0xFF8899AC),
    CodeNumber = Color(0xFF995A00),
    CodeAnnotation = Color(0xFF0E7490),
    CodeTag = Color(0xFF3A4FA0),
    TopBar = Color(0xFFF5FAFF),
    OnTopBar = Color(0xFF102338),
    OnTopBarMuted = Color(0xFF506880),
    PaneDivider = Color(0xFFDCE9F6),
    TopBarGradientStart = Color(0xFFFFFFFF),
    TopBarGradientEnd = Color(0xFFE9F2FC),
    Selected = Color(0xFFDBEAF9),
    Hover = Color(0xFFF0F6FD),
    Star = Color(0xFFB07C00),
    AccentPink = Color(0xFF1565C0),
    Neon = Color(0xFF1976D2),
    Glow = Color(0x00000000),
    SuccessText = Color(0xFF167A4C),
    FileName = Color(0xFF0D47A1),
    FileMeta = Color(0xFF51749B),
    BarShadow = Color(0x24102238)
)

// ======================= 纳美 · 潘多拉荧光蓝（Avatar） =======================
// 夜戏的纳美蓝：底色 #0D2C54，中间调 #1E5B8C，荧光的 #48A9C5 / #83D9DC
// 只在进度、光标、语法关键字上点亮。白天版反过来，用 #C8F4F9 的薄雾纸面
// 承托 #1E5B8C 的字，读起来像水下看文档，安静但不冷。

private val AvatarDark = SunPalette(
    dark = true,
    Bg = Color(0xF00B2545),
    Surface1 = Color(0xFF123A63),
    Surface2 = Color(0xFF0E2E52),
    Surface3 = Color(0xFF17456F),
    Surface4 = Color(0xFF1E537F),
    Hairline = Color(0x2A83D9DC),
    TextPrimary = Color(0xFFE8FBFF),
    TextSecondary = Color(0xFFA7D3DE),
    TextTertiary = Color(0xFF7BA8B8),
    Accent = Color(0xFF48A9C5),
    AccentSoft = Color(0x3348A9C5),
    AccentLine = Color(0x6E83D9DC),
    Folder = Color(0xFF83D9DC),
    File = Color(0xFF9BBCC9),
    Danger = Color(0xFFFF7A6B),
    Success = Color(0xFF4FE0C0),
    Warning = Color(0xFFFFC94D),
    Scrim = Color(0xCC06131F),
    CodeKeyword = Color(0xFF83D9DC),
    CodeString = Color(0xFF7FE8C8),
    CodeComment = Color(0xFF5E7F92),
    CodeNumber = Color(0xFFFFC94D),
    CodeAnnotation = Color(0xFFA5ECF5),
    CodeTag = Color(0xFF9BD6E8),
    TopBar = Color(0xFF061B33),
    OnTopBar = Color(0xFFE8FBFF),
    OnTopBarMuted = Color(0xFF9CC4D2),
    PaneDivider = Color(0xFF061B33),
    TopBarGradientStart = Color(0xFF123C63),
    TopBarGradientEnd = Color(0xFF061B33),
    Selected = Color(0x3D48A9C5),
    Hover = Color(0xFF17456F),
    Star = Color(0xFFFFD166),
    AccentPink = Color(0xFF1E5B8C),
    Neon = Color(0xFF83D9DC),
    Glow = Color(0x3348A9C5),
    SuccessText = Color(0xFF4FE0C0),
    FileName = Color(0xFFA7ECF7),
    FileMeta = Color(0xFF8FC5D4),
    BarShadow = Color(0x80000000)
)

private val AvatarLight = SunPalette(
    dark = false,
    Bg = Color(0xF0EDF9FC),
    Surface1 = Color(0xFFFFFFFF),
    Surface2 = Color(0xFFF3FBFD),
    Surface3 = Color(0xFFDFF3F8),
    Surface4 = Color(0xFFFFFFFF),
    Hairline = Color(0xFFCBE6EE),
    TextPrimary = Color(0xFF082238),
    TextSecondary = Color(0xFF40637A),
    TextTertiary = Color(0xFF62808F),
    Accent = Color(0xFF1E5B8C),
    AccentSoft = Color(0xFFDCF0F6),
    AccentLine = Color(0xFFA9D5E2),
    Folder = Color(0xFF17496E),
    File = Color(0xFF6E8A9B),
    Danger = Color(0xFFBF3A2E),
    Success = Color(0xFF0F7A6B),
    Warning = Color(0xFF97650A),
    Scrim = Color(0x66061220),
    CodeKeyword = Color(0xFF155A7A),
    CodeString = Color(0xFF0E7A6B),
    CodeComment = Color(0xFF86A0AE),
    CodeNumber = Color(0xFF97650A),
    CodeAnnotation = Color(0xFF0E7490),
    CodeTag = Color(0xFF2C6E9B),
    TopBar = Color(0xFFF4FCFE),
    OnTopBar = Color(0xFF0A2A40),
    OnTopBarMuted = Color(0xFF40637A),
    PaneDivider = Color(0xFFD6EBF2),
    TopBarGradientStart = Color(0xFFFFFFFF),
    TopBarGradientEnd = Color(0xFFE4F5FA),
    Selected = Color(0xFFDDEEF7),
    Hover = Color(0xFFECF9FC),
    Star = Color(0xFFB07C00),
    AccentPink = Color(0xFF48A9C5),
    Neon = Color(0xFF48A9C5),
    Glow = Color(0x00000000),
    SuccessText = Color(0xFF0F7A6B),
    FileName = Color(0xFF14496F),
    FileMeta = Color(0xFF3F7189),
    BarShadow = Color(0x24081828)
)

/**
 * 配色族：一张五色卡 + 亮/暗两套落地色板。
 * 设置页只展示 [swatches]，主题只按 [light]/[dark] 取色。
 */
@Immutable
data class PaletteFamily(
    val id: String,
    val name: String,
    val note: String,
    val swatches: List<Color>,
    val light: SunPalette,
    val dark: SunPalette
)

object Palettes {
    const val DEFAULT = "mineral"

    val Mineral = PaletteFamily(
        id = "mineral",
        name = "石青",
        note = "敦煌矿物蓝 · 沉稳石青",
        swatches = listOf(
            Color(0xFF0D47A1), Color(0xFF1565C0), Color(0xFF1976D2),
            Color(0xFFBBDEFB), Color(0xFFE3F2FD)
        ),
        light = MineralLight,
        dark = MineralDark
    )

    val Avatar = PaletteFamily(
        id = "avatar",
        name = "纳美",
        note = "潘多拉荧光蓝 · 深海浮光",
        swatches = listOf(
            Color(0xFF0D2C54), Color(0xFF1E5B8C), Color(0xFF48A9C5),
            Color(0xFF83D9DC), Color(0xFFC8F4F9)
        ),
        light = AvatarLight,
        dark = AvatarDark
    )

    val all: List<PaletteFamily> = listOf(Mineral, Avatar)

    fun byId(id: String?): PaletteFamily = all.firstOrNull { it.id == id } ?: Mineral

    fun of(id: String?, dark: Boolean): SunPalette = byId(id).let { if (dark) it.dark else it.light }
}

/** 兼容旧命名：默认族（石青）的亮/暗两套 */
val LightPalette: SunPalette = MineralLight
val DarkPalette: SunPalette = MineralDark
val AnimeLight = LightPalette
val AnimeDark = DarkPalette

private val LocalSunPalette = staticCompositionLocalOf { DarkPalette }

/** 全站取色入口：`SunColors.Accent` 在暗/亮主题下自动切换 */
val SunColors: SunPalette
    @Composable
    @ReadOnlyComposable
    get() = LocalSunPalette.current

/**
 * 动效令牌：进场缓出、退场缓入、页面内移动缓入缓出。
 */
object Motion {
    const val Fast = 180
    const val Base = 300
    const val Slow = 380
    const val Reveal = 460
    const val Page = 600

    val EaseIn = CubicBezierEasing(0.4f, 0f, 1f, 1f)
    val EaseOut = CubicBezierEasing(0f, 0f, 0.16f, 1f)
    val EaseInOut = CubicBezierEasing(0.42f, 0f, 0.18f, 1f)
    val Emphasized = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    fun press() = spring<Float>(dampingRatio = 0.55f, stiffness = Spring.StiffnessMediumLow)
    fun settle() = spring<Float>(dampingRatio = 0.85f, stiffness = Spring.StiffnessMedium)
    fun pop() = spring<Float>(dampingRatio = 0.7f, stiffness = Spring.StiffnessLow)
}

/**
 * 形状与度量的当前模板。
 *
 * 界面模板设置已经移除，这里固定为唯一一套「蓝系」模板，
 * 但保留 [SkinSpec] 抽象，避免 80 多处调用点连锁改动。
 */
private object SkinHolder {
    @Volatile
    var spec: SkinSpec = Skins.Blue
}

/** 当前模板（需要读更多字段时用这个） */
val LocalSkin = staticCompositionLocalOf { Skins.Blue }

/** 取当前模板，等价于 `LocalSkin.current` */
val SunSkin: SkinSpec
    @Composable
    @ReadOnlyComposable
    get() = LocalSkin.current

object SunShapes {
    val Small get() = SkinHolder.spec.small
    val Medium get() = SkinHolder.spec.medium
    val Large get() = SkinHolder.spec.large
    val Sheet get() = SkinHolder.spec.sheet
    val Pill get() = SkinHolder.spec.pill
    val Dialog get() = SkinHolder.spec.dialog
    val Tile get() = SkinHolder.spec.tile
}

/**
 * 全站共用的一套度量：文件列表、顶栏、底栏、全屏页读同一份数字。
 */
object Mt {
    private val s get() = SkinHolder.spec

    val BarHeight get() = s.barHeight
    val BottomHeight get() = s.bottomHeight
    val RowHeight get() = s.rowHeight
    val RowIcon get() = s.rowIcon
    val RowGutter get() = s.rowGutter

    val Title get() = s.title
    val BarMeta get() = s.barMeta
    val Name get() = s.nameSize
    val Meta get() = s.meta

    /** 路径越长标题越小，保证深路径也能读到尾部目录名 */
    fun titleSize(length: Int): androidx.compose.ui.unit.TextUnit {
        val base = s.title.value
        return when {
            length <= 22 -> base.sp
            length <= 30 -> (base - 2f).sp
            length <= 40 -> (base - 4f).sp
            else -> (base - 5f).sp
        }
    }
}

private fun typography(family: FontFamily?): Typography {
    fun TextStyle.withFamily(): TextStyle =
        if (family == null) this else this.copy(fontFamily = family)
    return Typography(
        displaySmall = TextStyle(fontWeight = FontWeight.Light, fontSize = 26.sp, letterSpacing = 0.sp)
            .withFamily(),
        titleLarge = TextStyle(fontWeight = FontWeight.Medium, fontSize = 19.sp, letterSpacing = 0.1.sp)
            .withFamily(),
        titleMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 15.sp, letterSpacing = 0.1.sp)
            .withFamily(),
        titleSmall = TextStyle(fontWeight = FontWeight.Normal, fontSize = 13.sp, letterSpacing = 0.1.sp)
            .withFamily(),
        bodyLarge = TextStyle(fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 21.sp)
            .withFamily(),
        bodyMedium = TextStyle(fontWeight = FontWeight.Normal, fontSize = 12.5.sp, lineHeight = 19.sp)
            .withFamily(),
        bodySmall = TextStyle(fontWeight = FontWeight.Light, fontSize = 11.sp, lineHeight = 16.sp)
            .withFamily(),
        labelLarge = TextStyle(fontWeight = FontWeight.Medium, fontSize = 13.sp, letterSpacing = 0.2.sp)
            .withFamily(),
        labelMedium = TextStyle(fontWeight = FontWeight.Normal, fontSize = 11.sp, letterSpacing = 0.3.sp)
            .withFamily(),
        labelSmall = TextStyle(fontWeight = FontWeight.Light, fontSize = 9.5.sp, letterSpacing = 0.4.sp)
            .withFamily()
    )
}

/** 数字统一使用等宽字体，避免滚动时宽度跳动 */
val NumberStyle = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontWeight = FontWeight.Normal,
    fontSize = 10.sp,
    letterSpacing = 0.sp
)

@Composable
fun SunDocumentTheme(
    mode: ThemeMode = ThemeMode.SYSTEM,
    paletteId: String = Palettes.DEFAULT,
    skinId: String = Skins.Blue.id,
    font: FontFamily? = null,
    /**
     * 壁纸是否真的在底下显示。
     *
     * 为 true 时把「页面底色」整体降成半透明：Bg 透出壁纸，Surface1/2 只做
     * 一层磨砂，文字对比度仍按 AA 保留。之前壁纸被蒙板整块盖住，根因就是
     * 页面根节点铺了一层 94% 不透明的 Bg，跟壁纸层无关。
     */
    wallpaper: Boolean = false,
    content: @Composable () -> Unit
) {
    val dark = mode.isDark(isSystemInDarkTheme())
    val skin = remember(skinId) { Skins.byId(skinId) }
    // 先绑定模板，再渲染子树：任何一处读 SunShapes / Mt 都是新值
    SkinHolder.spec = skin
    val base = Palettes.of(paletteId, dark)
    /*
     * 有壁纸时把所有面降到「一层薄雾」。
     *
     * 上一版只把 Bg 降透，Surface 还留在 0.84/0.88 —— 卡片照样是块实心板，
     * 壁纸只在行间隙里露一条边，看起来像「贴了一张图在背后但被盖住了」。
     * 这里把四个面一起压到 0.44–0.62，卡片之间靠描边与层次区分，
     * 不靠不透明度，壁纸纹理才能真正透上来。
     */
    val palette = if (!wallpaper) base else base.copy(
        wallpaper = true,
        Bg = base.Bg.copy(alpha = if (dark) 0.42f else 0.55f),
        Surface1 = base.Surface1.copy(alpha = if (dark) 0.56f else 0.62f),
        Surface2 = base.Surface2.copy(alpha = if (dark) 0.48f else 0.55f),
        Surface3 = base.Surface3.copy(alpha = if (dark) 0.42f else 0.48f),
        Surface4 = base.Surface4.copy(alpha = if (dark) 0.66f else 0.76f),
        TopBarGradientStart = base.TopBarGradientStart.copy(alpha = 0.66f),
        TopBarGradientEnd = base.TopBarGradientEnd.copy(alpha = 0.78f),
        Hairline = base.Hairline.copy(alpha = if (dark) 0.28f else 0.55f)
    )
    val scheme = if (dark) {
        darkColorScheme(
            primary = palette.Accent,
            onPrimary = Color.White,
            primaryContainer = palette.AccentLine,
            onPrimaryContainer = Color.White,
            background = palette.Bg,
            onBackground = palette.TextPrimary,
            surface = palette.Surface2,
            onSurface = palette.TextPrimary,
            surfaceVariant = palette.Surface3,
            onSurfaceVariant = palette.TextSecondary,
            surfaceContainer = palette.Surface3,
            surfaceContainerHigh = palette.Surface4,
            outline = palette.Hairline,
            error = palette.Danger,
            onError = Color.White
        )
    } else {
        lightColorScheme(
            primary = palette.Accent,
            onPrimary = Color.White,
            primaryContainer = palette.AccentLine,
            onPrimaryContainer = Color.White,
            background = palette.Bg,
            onBackground = palette.TextPrimary,
            surface = palette.Surface1,
            onSurface = palette.TextPrimary,
            surfaceVariant = palette.Surface3,
            onSurfaceVariant = palette.TextSecondary,
            surfaceContainer = palette.Surface1,
            surfaceContainerHigh = palette.Surface4,
            outline = palette.Hairline,
            error = palette.Danger,
            onError = Color.White
        )
    }
    val type = remember(font) { typography(font) }
    CompositionLocalProvider(LocalSunPalette provides palette, LocalSkin provides skin) {
        MaterialTheme(
            colorScheme = scheme,
            typography = type,
            shapes = MaterialTheme.shapes.copy(
                extraSmall = skin.small,
                small = skin.small,
                medium = skin.medium,
                large = skin.large,
                extraLarge = skin.sheet
            ),
            content = {
                /*
                 * 只在「形状模板」变化时重建子树：SkinHolder.spec 是普通变量，
                 * 不重建读不到新值。
                 *
                 * paletteId / font 绝不能进 key —— 颜色与字体都是通过
                 * CompositionLocal / MaterialTheme 下发的，读取方会自己重组；
                 * 一旦进 key，整个 MainScreen 会连同 remember 里的 pageStack
                 * 一起被丢掉，用户看到的就是「改个设置跳回首页」。
                 */
                key(skin.id) { content() }
            }
        )
    }
}

/**
 * 顶栏底色：全站唯一入口，所有页面（含查看器、工具页）都调它，
 * 因此顶栏颜色天然一致。
 */
@Composable
fun Modifier.topBarBackground(): Modifier = this.background(
    Brush.verticalGradient(
        listOf(
            LocalSunPalette.current.TopBarGradientStart,
            LocalSunPalette.current.TopBarGradientEnd
        )
    )
)

// ======================= 页面底色与毛玻璃 =======================

/**
 * 页面根底色。
 *
 * 壁纸在显示时**不铺任何底色**：以前这里是一层 94% 不透明的 Bg，壁纸只剩
 * 6% 透光，用户看到的就是「配了壁纸却一片纯色」。现在壁纸页让底色彻底透空，
 * 可读性交给上面那层毛玻璃卡片。
 */
@Composable
fun Modifier.pageBackground(): Modifier {
    val p = LocalSunPalette.current
    return if (p.wallpaper) this else this.background(p.Bg)
}

/**
 * 毛玻璃卡片。
 *
 * Compose 没有真正的「背景模糊」，这里用三层叠加做出磨砂玻璃的观感：
 * 一层低不透明度的面 + 顶部一道极淡的高光渐变 + 一圈 1dp 的亮边。
 * 关键是 [alpha] 压得很低（默认 0.30），壁纸纹理仍然透得出来 ——
 * 用户要的是「隐约隔了一层」，不是「贴了张不透明的板」。
 *
 * @param strength 0f–1f，越大越不透明。壁纸开启时建议 0.22–0.36。
 */
@Composable
fun Modifier.glassCard(
    radius: androidx.compose.ui.unit.Dp = 14.dp,
    strength: Float = 0.24f,
    border: Boolean = true,
    base: Color? = null
): Modifier {
    val p = LocalSunPalette.current
    val solid = base ?: p.Surface4
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(radius)
    val tint = if (p.wallpaper) {
        // 有壁纸：只留一层薄雾，让纹理穿过来
        // 2.7.0：整体再压一档。默认 0.24 时深色 0.34、浅色 0.42 都不到 ——
        // 壁纸纹理仍清晰，卡片只是「隐约隔了一层」，不再像贴了块半透明板。
        solid.copy(alpha = (if (p.dark) 0.30f else 0.40f) * strength.coerceIn(0f, 1.6f))
    } else {
        solid
    }
    var m = this
        .clip(shape)
        .background(tint)
    if (p.wallpaper) {
        // 顶部高光：模拟玻璃对上方光源的反射，越靠上越亮
        m = m.background(
            Brush.verticalGradient(
                0f to Color.White.copy(alpha = if (p.dark) 0.05f else 0.26f),
                0.55f to Color.Transparent
            )
        )
        if (border) {
            m = m.border(
                width = 0.8.dp,
                brush = Brush.verticalGradient(
                    0f to Color.White.copy(alpha = if (p.dark) 0.14f else 0.55f),
                    1f to Color.White.copy(alpha = if (p.dark) 0.04f else 0.16f)
                ),
                shape = shape
            )
        }
    }
    return m
}

/** 毛玻璃面板：给整页内容铺一层，比卡片更淡 */
@Composable
fun Modifier.glassPanel(): Modifier {
    val p = LocalSunPalette.current
    if (!p.wallpaper) return this
    return this
        .background(p.Surface1.copy(alpha = if (p.dark) 0.44f else 0.52f))
        .background(
            Brush.verticalGradient(
                0f to Color.White.copy(alpha = if (p.dark) 0.04f else 0.18f),
                0.4f to Color.Transparent
            )
        )
}
