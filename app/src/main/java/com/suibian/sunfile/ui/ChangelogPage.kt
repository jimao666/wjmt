package com.suibian.sunfile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wj.app.BuildConfig
import com.wj.app.data.ChangeEntry
import com.wj.app.data.Changelog
import com.wj.app.ui.theme.Mt
import com.wj.app.ui.theme.topBarBackground
import com.wj.app.ui.theme.SunColors
import com.wj.app.ui.theme.pageBackground
import androidx.compose.foundation.clickable
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateMapOf
/** 设置 → 历史更新：每个版本一屏可读的改动清单 */
@Composable
fun ChangelogPage(onBack: () -> Unit) {
    // entries[0] 是列表第一条 = 最新版本，页面打开默认展开它
    val expandStateMap = remember {
        val map = mutableStateMapOf<String, Boolean>()
        Changelog.entries.firstOrNull()?.version?.let { latestVer ->
            map[latestVer] = true
        }
        map
    }

    Column(
        Modifier
            .fillMaxSize()
            .pageBackground()
            .navigationBarsPadding()
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .topBarBackground()
                .statusBarsPadding()
                .height(Mt.BarHeight)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(46.dp)) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    "返回",
                    tint = SunColors.OnTopBar,
                    modifier = Modifier.size(21.dp)
                )
            }
            Text("历史更新", color = SunColors.OnTopBar, fontSize = 17.sp, fontWeight = FontWeight.Medium)
        }
        LazyColumn(contentPadding = PaddingValues(top = 6.dp, bottom = 24.dp)) {
            items(Changelog.entries, key = { it.version }) { entry ->
                VersionBlock(
                    entry = entry,
                    isExpanded = expandStateMap.getOrDefault(entry.version, false),
                    onToggle = { expandStateMap[entry.version] = !expandStateMap.getOrDefault(entry.version, false) }
                )
            }
        }
    }
}

@Composable
private fun VersionBlock(
    entry: ChangeEntry,
    isExpanded: Boolean,
    onToggle: () -> Unit
) {
    val current = entry.version == BuildConfig.VERSION_NAME
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        // 点击整行切换展开收起
        Row(
            modifier = Modifier.clickable { onToggle() },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "v${entry.version}",
                color = SunColors.TextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                fontFamily = FontFamily.Monospace
            )
            if (current) {
                Spacer(Modifier.width(7.dp))
                Text(
                    "最新版本",
                    color = SunColors.Accent,
                    fontSize = 9.sp,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(SunColors.AccentSoft)
                        .padding(horizontal = 7.dp, vertical = 2.dp)
                )
            }
            Spacer(Modifier.weight(1f))
            Text(
                if (isExpanded) "▲" else "▼",
                fontSize = 11.sp,
                color = SunColors.TextTertiary
            )
            Spacer(Modifier.width(8.dp))
            Text(entry.date, color = SunColors.TextTertiary, fontSize = 9.5.sp)
        }
        Spacer(Modifier.height(3.dp))
        Text(entry.title, color = SunColors.TextSecondary, fontSize = 11.5.sp)

        if (isExpanded) {
            Spacer(Modifier.height(8.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(com.wj.app.ui.theme.SunShapes.Small)
                    .background(SunColors.Surface1)
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                entry.items.forEach { item ->
                    Row(Modifier.padding(vertical = 3.dp)) {
                        Box(
                            Modifier
                                .padding(top = 6.dp)
                                .size(4.dp)
                                .clip(CircleShape)
                                .background(SunColors.Accent)
                        )
                        Spacer(Modifier.width(9.dp))
                        Text(
                            item,
                            color = SunColors.TextSecondary,
                            fontSize = 11.5.sp,
                            lineHeight = 17.sp
                        )
                    }
                }
            }
        }
    }
}
