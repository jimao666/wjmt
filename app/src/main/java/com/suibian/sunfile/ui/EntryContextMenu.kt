package com.suibian.sunfile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.suibian.sunfile.data.FileEntry
import com.suibian.sunfile.ui.theme.SunColors
import com.suibian.sunfile.ui.components.FileTypeBadge
import com.suibian.sunfile.ui.theme.SunShapes
import com.suibian.sunfile.util.Fmt
/** 长按菜单中的一项 */
class EntryAction(
    val icon: ImageVector,
    val label: String,
    val hint: String? = null,
    val danger: Boolean = false,
    val onClick: () -> Unit
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EntryActionMenu(
    entry: FileEntry,
    anchor: Offset,
    actions: List<EntryAction>,
    onDismiss: () -> Unit,
    stack: List<FileEntry> = emptyList()
) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.4f))
            .clickable { onDismiss() },
        contentAlignment = Alignment.Center // 👈 屏幕正中间
    ) {
        Surface(
            modifier = Modifier
                .padding(horizontal = 24.dp)
                .widthIn(max = if (stack.isNotEmpty()) 320.dp else 280.dp), // 多选时宽一点
            shape = RoundedCornerShape(24.dp),
            color = SunColors.Surface4,
            tonalElevation = 12.dp
        ) {
            Column(Modifier.padding(16.dp)) {
                // 👇 头部区域：单选显示名字，多选显示原来的堆叠卡
                if (stack.isNotEmpty()) {
                    StackedHeader(stack) // 这里调用原作者写好的多选堆叠头
                    HorizontalDivider(color = SunColors.Hairline, thickness = 0.5.dp)
                } else {
                    Text(
                        text = entry.name,
                        color = SunColors.TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(bottom = 12.dp)
                    )
                    HorizontalDivider(color = SunColors.Hairline, thickness = 0.5.dp)
                }
                
                // 👇 核心动作列表
                FlowRow(
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    maxItemsInEachRow = 2 // 👈 依然保持双排
                ) {
                    actions.forEach { action ->
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .width(100.dp)
                                .padding(vertical = 8.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    onDismiss()
                                    action.onClick()
                                }
                                .padding(6.dp)
                        ) {
                            Icon(
                                imageVector = action.icon,
                                contentDescription = action.label,
                                tint = if (action.danger) SunColors.Danger else SunColors.Accent,
                                modifier = Modifier.size(28.dp)
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = action.label,
                                color = if (action.danger) SunColors.Danger else SunColors.TextSecondary,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}
/**
 * 多选时的堆叠文件头。
 *
 * 一次选中十几个文件后，「这是哪个文件的菜单」变得没有意义 —— 菜单作用于全部。
 * 所以这里不做成列表，而是三张叠起来的卡：当前这张清晰，上下各露出一条边，
 * 手指上下滑就换一张，右下角标出「3 / 12」。滑动的只是展示，操作对象始终是全部。
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun StackedHeader(files: List<FileEntry>) {
    val state = androidx.compose.foundation.pager.rememberPagerState { files.size }
    Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp)) {
        androidx.compose.foundation.pager.VerticalPager(
            state = state,
            pageSize = androidx.compose.foundation.pager.PageSize.Fixed(52.dp),
            modifier = Modifier.fillMaxWidth().height(58.dp),
            pageSpacing = 4.dp
        ) { page ->
            val f = files[page]
            val selected = page == state.currentPage
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .clip(SunShapes.Small)
                    .background(
                        if (selected) SunColors.AccentSoft
                        else SunColors.Surface2.copy(alpha = 0.55f)
                    )
                    .padding(horizontal = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FileTypeBadge(f.file, f.isDir, 26.dp)
                Spacer(Modifier.width(9.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        f.name,
                        color = if (selected) SunColors.Accent else SunColors.TextPrimary,
                        fontSize = 12.5.sp,
                        fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        if (f.isDir) "文件夹" else Fmt.size(f.size),
                        color = SunColors.TextTertiary,
                        fontSize = 9.5.sp,
                        maxLines = 1
                    )
                }
            }
        }
        Spacer(Modifier.height(3.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "已选 ${files.size} 项 · 上下滑动查看",
                color = SunColors.TextTertiary,
                fontSize = 9.5.sp,
                modifier = Modifier.weight(1f)
            )
            Text(
                "${state.currentPage + 1} / ${files.size}",
                color = SunColors.Accent,
                fontSize = 9.5.sp,
                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace
            )
        }
    }
}
