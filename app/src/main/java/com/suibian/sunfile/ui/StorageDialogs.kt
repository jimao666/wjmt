package com.suibian.sunfile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import com.suibian.sunfile.ui.components.SunAlertDialog as AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.suibian.sunfile.data.DEFAULT_GROUP
import com.suibian.sunfile.ui.theme.SunColors
import com.suibian.sunfile.ui.theme.SunShapes

/** 侧边栏里由三点菜单触发的四个弹窗 */
enum class StorageDialog { AddLocal, AddNetwork, AddGroup, ManageGroups }

@Composable
fun StorageDialogHost(
    kind: StorageDialog,
    groups: List<String>,
    onDismiss: () -> Unit,
    onAddLocal: (String, String) -> Unit,
    onAddNetwork: (String, String, String, String, String) -> Unit,
    onAddGroup: (String) -> Unit,
    onRenameGroup: (String, String) -> Unit,
    onDeleteGroup: (String) -> Unit,
    /** 「添加本地存储」里跳到系统目录选择器，拿 SAF 授权 */
    onPickFolder: () -> Unit = {}
) {
    when (kind) {
        StorageDialog.AddLocal -> {
            var name by remember { mutableStateOf("") }
            var path by remember { mutableStateOf("/storage/emulated/0/") }
            Shell(
                title = "添加本地存储",
                confirm = "添加",
                onDismiss = onDismiss,
                onConfirm = { if (path.isNotBlank()) onAddLocal(name, path) },
                enabled = path.isNotBlank()
            ) {
                Text("路径", color = SunColors.TextTertiary, fontSize = 10.sp)
                Spacer(Modifier.height(6.dp))
                SunField(path, { path = it }, "/storage/emulated/0/Download", mono = true)
                Spacer(Modifier.height(10.dp))
                Text("显示名称（可留空）", color = SunColors.TextTertiary, fontSize = 10.sp)
                Spacer(Modifier.height(6.dp))
                SunField(name, { name = it }, "自动取末级目录名")
                Spacer(Modifier.height(14.dp))
                Text(
                    "Android/data、Termux 家目录这类受系统保护的目录，用系统选择器更稳："
                        + "系统会带回长期授权，不受 SELinux 限制。",
                    color = SunColors.TextTertiary,
                    fontSize = 10.sp,
                    lineHeight = 15.sp
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "用系统选择器选目录",
                    color = SunColors.Accent,
                    fontSize = 12.5.sp,
                    modifier = Modifier
                        .clip(SunShapes.Small)
                        .clickable { onPickFolder() }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }

        StorageDialog.AddNetwork -> {
            var name by remember { mutableStateOf("") }
            var kind by remember { mutableStateOf(com.suibian.sunfile.data.NetKind.SMB) }
            var host by remember { mutableStateOf("") }
            var port by remember { mutableStateOf("") }
            var user by remember { mutableStateOf("") }
            var pass by remember { mutableStateOf("") }
            var initial by remember { mutableStateOf("") }
            var note by remember { mutableStateOf("") }
            var charset by remember { mutableStateOf("UTF-8") }
            var group by remember { mutableStateOf(groups.firstOrNull() ?: DEFAULT_GROUP) }
            val scope = androidx.compose.runtime.rememberCoroutineScope()
            var testing by remember { mutableStateOf(false) }
            var testMsg by remember { mutableStateOf("") }

            /*
             * 按协议给默认端口：用户不填端口时不必自己记 21 / 22 / 445 / 5005。
             * SMB 走 445，SFTP 22，FTP 21，WebDAV 常见 5005（群晖）也可能 80/443，
             * 所以端口留空就交给驱动自己决定。
             */
            fun defaultPort(k: com.suibian.sunfile.data.NetKind): String = when (k) {
                com.suibian.sunfile.data.NetKind.SFTP -> "22"
                com.suibian.sunfile.data.NetKind.FTP,
                com.suibian.sunfile.data.NetKind.FTPS -> "21"
                com.suibian.sunfile.data.NetKind.SMB -> "445"
                else -> ""
            }

            fun encodePart(v: String): String =
                android.net.Uri.encode(v).replace("+", "%2B")

            /** 把分字段拼回驱动认识的 URI；空字段自动省略 */
            fun buildUri(): String {
                val h = host.trim()
                if (h.isEmpty()) return ""
                val auth = when {
                    user.isBlank() -> ""
                    pass.isBlank() -> "${encodePart(user.trim())}@"
                    else -> "${encodePart(user.trim())}:${encodePart(pass)}@"
                }
                val p = port.trim().let { if (it.isBlank()) defaultPort(kind) else it }
                val portPart = if (p.isBlank()) "" else ":$p"
                val path = initial.trim().trimStart('/')
                val pathPart = if (path.isBlank()) "" else "/$path"
                val frag = if (charset != "UTF-8") "#charset=$charset" else ""
                return "${kind.scheme}://$auth$h$portPart$pathPart$frag"
            }

            val built = buildUri()
            Shell(
                title = "添加网络存储",
                confirm = "添加",
                onDismiss = onDismiss,
                onConfirm = {
                    if (built.isNotBlank()) onAddNetwork(name, built, group, note, charset)
                },
                enabled = built.isNotBlank() && !testing
            ) {
                // 协议决定端口默认值与认证方式
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    com.suibian.sunfile.data.NetKind.entries.forEach { k ->
                        val on = k == kind
                        Text(
                            k.label,
                            color = if (on) androidx.compose.ui.graphics.Color.White else SunColors.TextSecondary,
                            fontSize = 10.5.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(7.dp))
                                .background(if (on) SunColors.Accent else SunColors.Surface3)
                                .clickable {
                                    kind = k
                                    // 端口还停在上一协议的默认值时，跟着换掉
                                    if (port.isBlank() || port == defaultPort(kind)) port = ""
                                }
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))
                FieldLabel("主机地址")
                SunField(host, { host = it }, when (kind) {
                    com.suibian.sunfile.data.NetKind.OBJECT -> "minio.local 或 s3.ap-east-1.amazonaws.com"
                    else -> "192.168.1.2 或 nas.local"
                }, mono = true)

                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(Modifier.weight(1f)) {
                        FieldLabel("端口")
                        SunField(
                            port,
                            { port = it.filter { c -> c.isDigit() } },
                            defaultPort(kind).ifBlank { "可选" },
                            mono = true
                        )
                    }
                    Column(Modifier.weight(1f)) {
                        FieldLabel(if (kind == com.suibian.sunfile.data.NetKind.OBJECT) "Access Key" else "用户名")
                        SunField(user, { user = it }, if (kind == com.suibian.sunfile.data.NetKind.OBJECT) "AK" else "可选")
                    }
                }

                Spacer(Modifier.height(10.dp))
                FieldLabel(if (kind == com.suibian.sunfile.data.NetKind.OBJECT) "Secret Key" else "密码")
                SunField(pass, { pass = it }, "可选", password = true)

                Spacer(Modifier.height(10.dp))
                FieldLabel("初始路径")
                SunField(
                    initial,
                    { initial = it },
                    when (kind) {
                        com.suibian.sunfile.data.NetKind.SMB -> "共享名，如 public"
                        com.suibian.sunfile.data.NetKind.WEBDAV -> "如 dav 或 remote.php/dav/files/me"
                        com.suibian.sunfile.data.NetKind.OBJECT -> "Bucket 名"
                        else -> "登录后进入的目录，可留空"
                    },
                    mono = true
                )

                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(Modifier.weight(1f)) {
                        FieldLabel("显示名称")
                        SunField(name, { name = it }, "家里的 NAS")
                    }
                    Column(Modifier.weight(0.8f)) {
                        FieldLabel("文件名编码")
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("UTF-8", "GBK").forEach { cs ->
                                val on = charset == cs
                                Text(
                                    cs,
                                    color = if (on) androidx.compose.ui.graphics.Color.White else SunColors.TextSecondary,
                                    fontSize = 10.sp,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(if (on) SunColors.Accent else SunColors.Surface3)
                                        .clickable { charset = cs }
                                        .padding(horizontal = 8.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                FieldLabel("备注")
                SunField(note, { note = it }, "如「公司文件服务器 · 只读」")

                Spacer(Modifier.height(10.dp))
                FieldLabel("分组")
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    groups.forEach { g ->
                        val on = g == group
                        Text(
                            g,
                            color = if (on) androidx.compose.ui.graphics.Color.White else SunColors.TextSecondary,
                            fontSize = 10.5.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (on) SunColors.Accent else SunColors.Surface3)
                                .clickable { group = g }
                                .padding(horizontal = 9.dp, vertical = 5.dp)
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))
                // 拼出来的地址给用户看一眼，避免「填了但连不上」时无从判断
                Text(
                    built.ifBlank { "填写主机地址后自动生成链接" },
                    color = if (built.isBlank()) SunColors.TextTertiary else SunColors.FileMeta,
                    fontSize = 9.5.sp,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                    maxLines = 3,
                    lineHeight = 14.sp
                )

                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (testing) "连接中…" else "测试连接",
                        color = if (built.isNotBlank() && !testing) SunColors.Accent else SunColors.TextTertiary,
                        fontSize = 10.5.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(enabled = built.isNotBlank() && !testing) {
                                testing = true
                                testMsg = ""
                                scope.launch {
                                    val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                        runCatching {
                                            com.suibian.sunfile.data.remote.RemoteFsFactory.open(
                                                com.suibian.sunfile.data.NetworkMount(
                                                    name.ifBlank { "test" }, built, group, kind
                                                )
                                            ).use { fs -> fs.list(fs.rootPath).size }
                                        }.getOrElse { e -> e.message ?: "连接失败" }
                                    }
                                    testMsg = if (r is Int) "连接成功 · 根目录 $r 项" else "失败：$r"
                                    testing = false
                                }
                            }
                            .padding(horizontal = 8.dp, vertical = 5.dp)
                    )
                    if (testMsg.isNotEmpty()) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            testMsg,
                            color = if (testMsg.startsWith("连接成功")) SunColors.Success else SunColors.Warning,
                            fontSize = 10.sp,
                            maxLines = 2,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        StorageDialog.AddGroup -> {
            var name by remember { mutableStateOf("") }
            Shell(
                title = "添加网络分组",
                confirm = "创建",
                onDismiss = onDismiss,
                onConfirm = { onAddGroup(name) },
                enabled = name.isNotBlank()
            ) {
                Text("分组名称", color = SunColors.TextTertiary, fontSize = 10.sp)
                Spacer(Modifier.height(6.dp))
                SunField(name, { name = it }, "如「公司」「家里」")
            }
        }

        StorageDialog.ManageGroups -> {
            Shell(
                title = "管理工具分组",
                confirm = "完成",
                onDismiss = onDismiss,
                onConfirm = onDismiss,
                enabled = true
            ) {
                Text(
                    "默认分组不可删除；删除其他分组时，组内网络存储会退回默认分组。",
                    color = SunColors.TextTertiary,
                    fontSize = 10.sp,
                    lineHeight = 15.sp
                )
                Spacer(Modifier.height(10.dp))
                Column {
                    groups.forEach { g ->
                        var editing by remember(g) { mutableStateOf(false) }
                        var draft by remember(g) { mutableStateOf(g) }
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (editing) {
                                Box(Modifier.weight(1f)) {
                                    SunField(draft, { draft = it }, g)
                                }
                                Text(
                                    "保存",
                                    color = SunColors.Accent,
                                    fontSize = 11.5.sp,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable {
                                            if (draft.isNotBlank()) onRenameGroup(g, draft)
                                            editing = false
                                        }
                                        .padding(horizontal = 8.dp, vertical = 5.dp)
                                )
                            } else {
                                Text(
                                    g,
                                    color = SunColors.TextPrimary,
                                    fontSize = 12.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    "重命名",
                                    color = SunColors.TextSecondary,
                                    fontSize = 11.sp,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable { editing = true }
                                        .padding(horizontal = 8.dp, vertical = 5.dp)
                                )
                                if (g != DEFAULT_GROUP) {
                                    Icon(
                                        Icons.Outlined.Delete,
                                        "删除",
                                        tint = SunColors.TextTertiary,
                                        modifier = Modifier
                                            .padding(start = 2.dp)
                                            .clickable { onDeleteGroup(g) }
                                            .padding(6.dp)
                                    )
                                }
                            }
                        }
                        Hairline()
                    }
                }
            }
        }
    }
}

/** 统一外观的对话框外壳 */
@Composable
private fun FieldLabel(text: String) {
    Text(text, color = SunColors.TextTertiary, fontSize = 10.sp)
    Spacer(Modifier.height(5.dp))
}

@Composable
private fun Shell(
    title: String,
    confirm: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    enabled: Boolean,
    content: @Composable ColumnScope.() -> Unit
) {
    // 与其他弹窗同一把尺子：居中、92% 宽 / 440dp 上限 / 22dp 圆角
    com.suibian.sunfile.ui.components.SunDialog(onDismiss = onDismiss) {
        com.suibian.sunfile.ui.components.SunDialogHeader(title = title, onClose = onDismiss)
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 400.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
        ) { content() }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "取消",
                color = SunColors.TextSecondary,
                fontSize = 13.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onDismiss() }
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            )
            Text(
                confirm,
                color = if (enabled) SunColors.Accent else SunColors.TextTertiary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(enabled = enabled) { onConfirm() }
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            )
        }
    }
}
