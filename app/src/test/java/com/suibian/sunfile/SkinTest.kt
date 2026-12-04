package com.suibian.sunfile

import com.suibian.sunfile.ui.theme.AnimeDark
import com.suibian.sunfile.ui.theme.AnimeLight
import com.suibian.sunfile.ui.theme.DividerMode
import com.suibian.sunfile.ui.theme.Palettes
import com.suibian.sunfile.ui.theme.Skins
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 视觉常量是全局唯一的来源：数值一旦互相矛盾（图标比行高还大、圆角为负），
 * 整个列表会在某些机型上塌掉。这里把唯一模板与蓝系色板的硬约束锁住。
 *
 * 2.2.0 起「界面模板」设置项已移除，模板归一为 [Skins.Blue]，
 * 测试随之改为锁定这套蓝系的可用性，以及旧 id 的兼容回退。
 */
class SkinTest {

    private val blue = Skins.Blue

    private fun androidx.compose.ui.graphics.Color.luminance(): Float =
        0.2126f * red + 0.7152f * green + 0.0722f * blue

    @Test
    fun onlyOneTemplateAndLegacyIdsFallBack() {
        assertEquals(1, Skins.all.size)
        assertEquals("blue", blue.id)
        // 设置里存的是字符串，老版本升级后读到 classic / paper 也必须回到蓝系
        assertEquals(blue, Skins.byId(null))
        assertEquals(blue, Skins.byId("classic"))
        assertEquals(blue, Skins.byId("不存在的模板"))
    }

    @Test
    fun templateFitsTheRow() {
        assertTrue("图标不能吃掉整行", blue.rowIcon.value <= blue.rowHeight.value - 8)
        assertTrue("行高必须能放下两行文字", blue.rowHeight.value >= blue.nameSize.value * 2.4f)
        assertTrue("主文字不能小于元信息", blue.nameSize.value > blue.meta.value)
        assertTrue("标题不能小于行文字", blue.title.value >= blue.nameSize.value)
        assertTrue("边距不能为负", blue.rowGutter.value >= 0)
        assertTrue("底栏不能比顶栏高太多", blue.bottomHeight.value <= blue.barHeight.value + 12)
        assertEquals(DividerMode.INSET, blue.divider)
    }

    @Test
    fun wallpaperShowsThroughTheChrome() {
        assertTrue("蓝系模板要标记为半透明色板", blue.anime)
        // 底色留一点透光，壁纸才会在页面空白处显出氛围
        assertTrue("深色底必须留出透明度", AnimeDark.Bg.alpha < 1f)
        assertTrue("浅色底必须留出透明度", AnimeLight.Bg.alpha < 1f)
        // 但列表卡片必须完全不透明 —— 这是可读性的下限
        assertEquals(1f, AnimeLight.Surface1.alpha)
        assertEquals(1f, AnimeDark.Surface1.alpha)
        // 顶栏两端不同色，才会出现渐变
        assertNotEquals(AnimeDark.TopBarGradientStart, AnimeDark.TopBarGradientEnd)
        assertNotEquals(AnimeLight.TopBarGradientStart, AnimeLight.TopBarGradientEnd)
    }

    @Test
    fun semanticColorsNeverSwapRoles() {
        val light = AnimeLight
        // 删除必须用红，不能是蓝：两者一旦混用，「蓝=危险」的误读会传遍全站
        assertNotEquals("危险色应是红而不是主蓝", light.Danger, light.AccentPink)
        assertTrue("危险色必须不透明，弹窗里不能透底", light.Danger.alpha == 1f)
        assertNotEquals(light.Accent, light.Danger)
        // 选中底要能看清文件名：必须很浅，不能是主蓝本色
        assertNotEquals("选中底不能等于主蓝", light.Selected, light.Accent)
        assertTrue(
            "选中底必须足够浅（亮度接近白）",
            light.Selected.red > 0.85f && light.Selected.green > 0.88f && light.Selected.blue > 0.9f
        )
        // 深色模式同样成立
        val dark = AnimeDark
        assertNotEquals(dark.Danger, dark.AccentPink)
        assertNotEquals(dark.Accent, dark.Danger)
    }

    @Test
    fun bothPaletteFamiliesAreUsable() {
        assertEquals("必须有两套配色族", 2, Palettes.all.size)
        assertEquals("mineral", Palettes.DEFAULT)
        // 未知 id 回退到默认族，老版本存下来的空值也能开起来
        assertEquals(Palettes.Mineral, Palettes.byId(null))
        assertEquals(Palettes.Mineral, Palettes.byId("不存在"))
        assertEquals("avatar", Palettes.byId("avatar").id)

        Palettes.all.forEach { fam ->
            assertEquals("五色卡", 5, fam.swatches.size)
            assertTrue("亮色底色要比正文亮", fam.light.Bg.luminance() > fam.light.TextPrimary.luminance())
            assertTrue("暗色底色要比正文暗", fam.dark.Bg.luminance() < fam.dark.TextPrimary.luminance())
            // 选中底必须浅到能压住正文，又深不过主蓝
            assertTrue(fam.light.Selected.red > 0.83f)
            assertTrue(fam.light.Selected.green > 0.86f)
            assertTrue(fam.light.Selected.blue > 0.9f)
            // 文件名与元信息都在蓝相上，且不相同
            assertTrue(fam.light.FileName.blue > fam.light.FileName.red)
            assertTrue(fam.dark.FileName.blue > fam.dark.FileName.red)
            assertNotEquals(fam.light.FileName, fam.light.FileMeta)
        }
    }

    @Test
    fun fileNamesAreBlue() {
        // 文件名与元信息是两支深浅不同的蓝：主次分明，又不会跑出蓝色系
        listOf(AnimeLight, AnimeDark).forEach { p ->
            assertTrue("文件名应偏蓝", p.FileName.blue > p.FileName.red)
            assertTrue("元信息应偏蓝", p.FileMeta.blue > p.FileMeta.red)
            assertNotEquals("文件名与元信息不能同色", p.FileName, p.FileMeta)
            assertNotEquals("文件名不能等于正文色", p.FileName, p.TextPrimary)
        }
    }

    @Test
    fun topBarIsConsistentAcrossModes() {
        // 所有页面共用 topBarBackground()，两种模式下都要和正文色有足够反差
        assertNotEquals(AnimeLight.TopBar, AnimeLight.Bg)
        assertNotEquals(AnimeDark.TopBar, AnimeDark.Bg)
        assertTrue("浅色顶栏上的文字必须是深色", AnimeLight.OnTopBar.red < 0.4f)
        assertTrue("深色顶栏上的文字必须是浅色", AnimeDark.OnTopBar.red > 0.8f)
    }
}
