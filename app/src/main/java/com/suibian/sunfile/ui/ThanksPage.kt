package com.suibian.sunfile.ui

import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.suibian.sunfile.data.Credit
import com.suibian.sunfile.data.CreditInfo
import com.suibian.sunfile.data.Credits
import com.suibian.sunfile.ui.theme.Mt
import com.suibian.sunfile.ui.theme.SunColors
import com.suibian.sunfile.ui.theme.pageBackground
import com.suibian.sunfile.ui.theme.SunShapes
import com.suibian.sunfile.ui.theme.topBarBackground
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 特别鸣谢页。
 *
 * 每个贡献者 / 依赖项目一张卡片：左边头像、右边名称与贡献说明。
 * 名称与头像走 GitHub API（仓库取 owner、用户取本人），
 * 贡献说明是本地文案；网络不可用时退回本地名称 + 首字母头像，页面照样完整。
 */
@Composable
fun ThanksPage(onBack: () -> Unit) {
    val context = LocalContext.current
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
            Column(Modifier.weight(1f)) {
                Text("特别鸣谢", color = SunColors.OnTopBar, fontSize = 16.5.sp, fontWeight = FontWeight.Medium)
                Text(
                    "${Credits.ALL.size} 位开发者与开源项目",
                    color = SunColors.OnTopBarMuted,
                    fontSize = 10.sp
                )
            }
        }

        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            item {
                Text(
                    "这个应用站在很多人的肩膀上。下面每一个项目都真实参与了它的某个功能，" +
                        "名称与头像来自 GitHub，说明写的是它在这里具体做了什么。",
                    color = SunColors.TextSecondary,
                    fontSize = 11.sp,
                    lineHeight = 17.sp,
                    modifier = Modifier.padding(horizontal = 2.dp, vertical = 4.dp)
                )
            }
            val groups = Credits.ALL.groupBy { it.group }
            listOf("思想家", "操盘手", "核心", "组件", "基础").forEach { group ->-
                val items = groups[group] ?: return@forEach
                item(key = "head-$group") {
                    Text(
                        group,
                        color = SunColors.TextTertiary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(start = 2.dp, top = 8.dp, bottom = 1.dp)
                    )
                }
                items(items.size) { index ->
                    CreditCard(items[index]) {
                        runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse(items[index].htmlUrl))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun CreditCard(credit: Credit, onClick: () -> Unit) {
    val context = LocalContext.current
    val info by produceState(CreditInfo(credit.fallbackName, ""), credit.id) {
        value = withContext(Dispatchers.IO) { Credits.info(context, credit) }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(SunShapes.Medium)
            .background(SunColors.Surface1)
            .combinedClickable(
                onClick = { onClick() },
                onLongClick = {
                    // 长按复制主页/仓库地址，比「点开浏览器再复制」快一步
                    val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                        as android.content.ClipboardManager
                    cm.setPrimaryClip(
                        android.content.ClipData.newPlainText("link", credit.htmlUrl)
                    )
                    android.widget.Toast.makeText(context, "链接已复制", android.widget.Toast.LENGTH_SHORT).show()
                }
            )
            .padding(horizontal = 13.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Avatar(url = info.avatar, name = info.name.ifBlank { credit.fallbackName }, size = 50.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    info.name.ifBlank { credit.fallbackName },
                    color = SunColors.FileName,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    if (credit.user) "开发者" else "项目",
                    color = SunColors.TextTertiary,
                    fontSize = 8.5.sp,
                    modifier = Modifier
                        .clip(SunShapes.Pill)
                        .background(SunColors.Surface3)
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                credit.blurb,
                color = SunColors.TextSecondary,
                fontSize = 10.5.sp,
                lineHeight = 15.sp
            )
        }
        Icon(
            Icons.Outlined.OpenInNew,
            null,
            tint = SunColors.TextTertiary,
            modifier = Modifier.size(14.dp)
        )
    }
}

/** 头像：网络图解码后画成圆形，失败或还没到时用首字母占位 */
@Composable
private fun Avatar(url: String, name: String, size: Dp) {
    var bitmap by remember(url) { mutableStateOf<ImageBitmap?>(null) }
    androidx.compose.runtime.LaunchedEffect(url) {
        if (url.isBlank()) return@LaunchedEffect
        val bytes = withContext(Dispatchers.IO) { Credits.avatarBytes(url) }
        if (bytes != null) {
            bitmap = withContext(Dispatchers.Default) {
                runCatching {
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                }.getOrNull()
            }
        }
    }
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(SunColors.Surface3),
        contentAlignment = Alignment.Center
    ) {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Text(
                name.take(1).uppercase(),
                color = SunColors.Accent,
                fontSize = 18.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

/** 空的占位颜色，避免 lint 报未使用 */
@Suppress("unused")
private val Transparent = Color.Transparent
