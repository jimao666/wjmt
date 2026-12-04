package com.suibian.sunfile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Router
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.suibian.sunfile.data.NetworkMount
import com.suibian.sunfile.ui.components.sunDialogFrame
import com.suibian.sunfile.ui.theme.SunColors
import com.suibian.sunfile.ui.theme.glassCard
import com.suibian.sunfile.ui.theme.SunShapes

/**
 * 「网络工具」选择面板。
 *
 * 侧栏底部的入口只占一行，点开后用卡片把远程、串流、MCP 这些和网络打交道的
 * 工具一次摊平 —— 比塞进侧栏列表更省空间，也不用每个都占一个常驻位置。
 */
@Composable
fun NetworkToolsDialog(
    networks: List<NetworkMount>,
    onOpenTool: (AppTool) -> Unit,
    onOpenNetwork: (NetworkMount) -> Unit,
    onAddNetwork: () -> Unit,
    onDismiss: () -> Unit
) {
    val tools = AppTool.entries.filter { it.network }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            Modifier
                .sunDialogFrame()
                .clip(RoundedCornerShape(com.suibian.sunfile.ui.components.DialogSpec.Radius))
                .background(SunColors.Surface4)
                .padding(bottom = 8.dp)
        ) {
            // 顶部：标题 + 一句话说明，不加分隔线，靠留白分隔
            Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 18.dp)) {
                Text(
                    "网络工具",
                    color = SunColors.TextPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Medium
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    "远程、串流与 MCP —— 选一个开始",
                    color = SunColors.TextTertiary,
                    fontSize = 11.sp
                )
            }

            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 452.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 12.dp)
            ) {
                tools.chunked(2).forEach { line ->
                    Row(
                        Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        line.forEach { tool ->
                            NetworkToolCard(
                                title = tool.label,
                                subtitle = toolBlurb(tool),
                                icon = tool.icon,
                                modifier = Modifier.weight(1f)
                            ) { onOpenTool(tool) }
                        }
                        if (line.size == 1) Spacer(Modifier.weight(1f))
                    }
                }

                if (networks.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "已连接的网络存储",
                        color = SunColors.TextTertiary,
                        fontSize = 10.sp,
                        modifier = Modifier.padding(start = 4.dp, bottom = 6.dp)
                    )
                    networks.forEach { net ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(bottom = 6.dp)
                                .glassCard(radius = 14.dp, strength = 0.9f, base = SunColors.Surface3)
                                .clickable { onOpenNetwork(net) }
                                .padding(horizontal = 12.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Outlined.Router,
                                null,
                                tint = SunColors.FileName,
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    net.name,
                                    color = SunColors.FileName,
                                    fontSize = 12.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    net.uri,
                                    color = SunColors.FileMeta,
                                    fontSize = 9.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { onAddNetwork() }
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "＋ 添加网络存储",
                        color = SunColors.Accent,
                        fontSize = 12.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun NetworkToolCard(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier
            .height(116.dp)
            .glassCard(radius = 18.dp, strength = 0.9f, base = SunColors.Surface3)
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 12.dp)
    ) {
        Box(
            Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(
                    Brush.linearGradient(
                        listOf(SunColors.Accent, SunColors.AccentPink)
                    )
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, null, tint = Color.White, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.height(9.dp))
        Text(
            title,
            color = SunColors.TextPrimary,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(2.dp))
        Text(
            subtitle,
            color = SunColors.TextTertiary,
            fontSize = 9.5.sp,
            lineHeight = 13.sp,
            maxLines = 2,
            minLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private fun toolBlurb(tool: AppTool): String = when (tool) {
    AppTool.REMOTE -> "起一个 HTTP 服务，在电脑浏览器里管手机文件"
    AppTool.STREAM -> "局域网点播视频与音乐，手机当片源"
    AppTool.MCP -> "把文件能力暴露给外部 AI 客户端"
    AppTool.PAYLOAD -> "生成并推送到另一台设备执行"
    else -> ""
}
