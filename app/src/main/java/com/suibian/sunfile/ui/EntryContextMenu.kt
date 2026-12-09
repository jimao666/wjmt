package com.suibian.sunfile.ui

import androidx.activity.compose.BackHandler // 👈 必须加这个，用来监听返回键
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
import com.suibian.sunfile.ui.components.FileTypeBadge
import com.suibian.sunfile.ui.theme.SunColors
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
    // 👇 核心大招：监听手机物理/手势返回键，按一下直接关菜单
    BackHandler(enabled = true) {
        onDismiss()
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.4f))
            .clickable { onDismiss() },
        contentAlignment = Alignment.Center 
    ) {
        Surface(
            modifier = Modifier
                .padding(horizontal = 16.dp) // 宽度缩小一点，给一行4个留出空间
                .widthIn(max = 320.dp), 
            shape = RoundedCornerShape(20.dp),
            color = SunColors.Surface4,
            tonalElevation = 8.dp
        ) {
            Column(Modifier.padding(12.dp)) {
                // 顶部信息栏
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FileTypeBadge(entry.file, entry.isDir, 32.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            entry.name,
                            color = SunColors.TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            if (entry.isDir) "文件夹" else Fmt.size(entry.size),
                            color = SunColors.TextTertiary,
                            fontSize = 10.sp
                        )
                    }
                }
                
                HorizontalDivider(color = SunColors.Hairline, thickness = 0.5.dp, modifier = Modifier.padding(vertical = 6.dp))
                
                // 👇 核心改动：一排 4 个网格
                FlowRow(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly, // 均分
                    maxItemsInEachRow = 4 // 👈 改成一排 4 个！
                ) {
                    actions.forEach { action ->
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .width(72.dp) // 👈 每列宽度缩小，刚好够一行 4 个
                                .padding(vertical = 6.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    onDismiss()
                                    action.onClick()
                                }
                                .padding(4.dp)
                        ) {
                            // 图标底板
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .background(
                                        color = if (action.danger) SunColors.Danger.copy(alpha = 0.1f) else SunColors.AccentSoft,
                                        shape = RoundedCornerShape(10.dp)
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = action.icon,
                                    contentDescription = action.label,
                                    tint = if (action.danger) SunColors.Danger else SunColors.Accent,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            // 文字稍微缩小，防止挤到下一行
                            Text(
                                text = action.label,
                                color = if (action.danger) SunColors.Danger else SunColors.TextSecondary,
                                fontSize = 10.sp, // 👈 字体降到 10sp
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
