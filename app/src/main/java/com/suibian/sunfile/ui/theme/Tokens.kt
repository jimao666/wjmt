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
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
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
 * 一套完整色板 —— 全站只有「蓝」一个色相在说话。
 *
 * 层级靠 1%–4% 的明度差建立，不靠描边；蓝只出现在文件名、选中态、
 * 进度与可点击的入口，其余一律用冷中性灰蓝，保证长时间扫读不疲劳。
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
    val BarShadow: Color = Color(0x33000000)
)

/**
 * 深色：藏蓝底 + 一层薄光。
 * 面板间的明度差控制在 1%–3%，只有选中行与当前栏允许轻微发亮。
 */
val DarkPalette = SunPalette(
    dark = true,
    // 底色压得更深一点、蓝相更纯，白天的冷白纸面在夜里换成深海蓝
    Bg = Color(0xF20A111F),
    Surface1 = Color(0xFF111B2C),
    Surface2 = Color(0xFA0D1626),
    Surface3 = Color(0xFF172337),
    Surface4 = Color(0xFF1C2A42),
    Hairline = Color(0x2E6FA8FF),
    TextPrimary = Color(0xFFE9F1FF),
    TextSecondary = Color(0xFFA6B8D2),
    TextTertiary = Color(0xFF7A8CA6),
    // 主蓝比上一版更饱和：深底上偏灰的蓝会「脏」，这里拉回纯蓝
    Accent = Color(0xFF4C8DFF),
    AccentSoft = Color(0x264C8DFF),
    AccentLine = Color(0x66639BFF),
    Folder = Color(0xFF6EB0FF),
    File = Color(0xFF8B9FBB),
    Danger = Color(0xFFFF6B6B),
    Success = Color(0xFF34D399),
    Warning = Color(0xFFFFC24D),
    Scrim = Color(0xCC04090F),
    CodeKeyword = Color(0xFF82B8FF),
    CodeString = Color(0xFF5FE3B0),
    CodeComment = Color(0xFF66788F),
    CodeNumber = Color(0xFFFFC24D),
    CodeAnnotation = Color(0xFF4FD8FF),
    CodeTag = Color(0xFF9FB4FF),
    TopBar = Color(0xFF070D18),
    OnTopBar = Color(0xFFEDF4FF),
    OnTopBarMuted = Color(0xFF93A6C2),
    PaneDivider = Color(0xFF070D18),
    // 顶栏自上而下从藏蓝收到近黑，给「栏浮在内容之上」一点体积感
    TopBarGradientStart = Color(0xFF0F1B2F),
    TopBarGradientEnd = Color(0xFF070D18),
    Selected = Color(0x334C8DFF),
    Hover = Color(0xFF172337),
    Star = Color(0xFFFFD166),
    AccentPink = Color(0xFF4C8DFF),
    Neon = Color(0xFF56C8FF),
    Glow = Color(0x334C8DFF),
    SuccessText = Color(0xFF34D399),
    FileName = Color(0xFF8CBEFF),
    FileMeta = Color(0xFF7FA6D4),
    BarShadow = Color(0x80000000)
)

/** 亮色：冷白纸面 + 蓝字，正文对比度按 AA 以上定。 */
val LightPalette = SunPalette(
    dark = false,
    Bg = Color(0xF2F5F9FF),
    Surface1 = Color(0xFFFFFFFF),
    Surface2 = Color(0xFFEFF5FD),
    Surface3 = Color(0xFFE5EDF9),
    Surface4 = Color(0xFFFFFFFF),
    Hairline = Color(0xFFDCE6F4),
    TextPrimary = Color(0xFF16233A),
    TextSecondary = Color(0xFF5D6E87),
    TextTertiary = Color(0xFF8698B0),
    Accent = Color(0xFF2F7BF6),
    AccentSoft = Color(0xFFE2EEFF),
    AccentLine = Color(0xFFB7D2F7),
    Folder = Color(0xFF2F7BF6),
    File = Color(0xFF7A8CA6),
    Danger = Color(0xFFD93B3B),
    Success = Color(0xFF128A54),
    Warning = Color(0xFFAE6B00),
    Scrim = Color(0x660B1220),
    CodeKeyword = Color(0xFF1B5FD0),
    CodeString = Color(0xFF0A7B52),
    CodeComment = Color(0xFF8395AC),
    CodeNumber = Color(0xFF9A5B00),
    CodeAnnotation = Color(0xFF0E7490),
    CodeTag = Color(0xFF3F51B5),
    TopBar = Color(0xFFEFF5FF),
    OnTopBar = Color(0xFF14243C),
    OnTopBarMuted = Color(0xFF5D6E87),
    PaneDivider = Color(0xFFDCE6F4),
    TopBarGradientStart = Color(0xFFF7FAFF),
    TopBarGradientEnd = Color(0xFFEAF2FF),
    Selected = Color(0xFFE2EEFF),
    Hover = Color(0xFFEFF5FD),
    Star = Color(0xFFC98A00),
    AccentPink = Color(0xFF2F7BF6),
    Neon = Color(0xFF1E9BC4),
    Glow = Color(0x00000000),
    SuccessText = Color(0xFF128A54),
    FileName = Color(0xFF1F63D6),
    FileMeta = Color(0xFF4A80C8),
    BarShadow = Color(0x1F1B3A6B)
)

/** 兼容旧命名：现在只有一套蓝系色板，亮/暗两个版本 */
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
    accent: Long = 0L,
    skinId: String = Skins.Blue.id,
    font: FontFamily? = null,
    content: @Composable () -> Unit
) {
    val dark = mode.isDark(isSystemInDarkTheme())
    val skin = remember(skinId) { Skins.byId(skinId) }
    // 先绑定模板，再渲染子树：任何一处读 SunShapes / Mt 都是新值
    SkinHolder.spec = skin
    val base = if (dark) DarkPalette else LightPalette
    // 用户在设置里挑了主题色就替换强调色，其余语义色不动
    val palette = if (accent != 0L) {
        val c = Color(accent)
        base.copy(
            Accent = c,
            AccentSoft = c.copy(alpha = if (dark) 0.20f else 0.12f),
            AccentLine = c.copy(alpha = if (dark) 0.55f else 0.35f),
            Selected = c.copy(alpha = if (dark) 0.18f else 0.14f),
            FileName = if (dark) c.copy(alpha = 0.95f) else c
        )
    } else base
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
                // 换模板/换字体时整棵子树重建，保证新形状与新字体落到每一行上
                key(skin.id, font) { content() }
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
