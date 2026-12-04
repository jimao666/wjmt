package com.suibian.sunfile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.suibian.sunfile.data.crypto.PqSeal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import com.suibian.sunfile.ui.components.SunDialog
import com.suibian.sunfile.ui.components.SunDialogHeader
import com.suibian.sunfile.ui.theme.SunColors
import com.suibian.sunfile.ui.theme.SunShapes

/**
 * 文件加密对话框（2.7.0 起统一入口）。
 *
 * 以前「后量子加密」是一个独立菜单项，和压缩包的密码加密各走各的；
 * 现在只留一个入口，算法在弹窗里选：
 *  - AES-256-GCM：纯口令，最快；
 *  - 后量子：FrodoKEM-640 封装会话密钥；
 *  - 混合：口令 + 后量子双层（默认）。
 * 产物统一为 `.sunpq`，再次打开时会自动识别算法。
 */
@Composable
fun EncryptDialog(
    count: Int,
    onDismiss: () -> Unit,
    onConfirm: (password: String, alg: PqSeal.Alg) -> Unit
) {
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var alg by remember { mutableStateOf(PqSeal.Alg.HYBRID) }
    val match = password.isNotEmpty() && password == confirm
    val strength = PqSeal.strengthHint(password)

    SunDialog(onDismiss = onDismiss) {
        SunDialogHeader(
            title = "文件加密",
            subtitle = "对 $count 项加密，输出 .sunpq",
            onClose = onDismiss
        )
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
        ) {
            Text("加密方式", color = SunColors.TextTertiary, fontSize = 10.sp)
            Spacer(Modifier.height(6.dp))
            PqSeal.Alg.values().forEach { item ->
                val on = item == alg
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp)
                        .clip(SunShapes.Medium)
                        .background(if (on) SunColors.AccentSoft else SunColors.Surface2)
                        .clickable { alg = item }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            item.label,
                            color = if (on) SunColors.Accent else SunColors.TextPrimary,
                            fontSize = 12.5.sp,
                            fontWeight = if (on) FontWeight.Medium else FontWeight.Normal
                        )
                        Text(item.note, color = SunColors.TextTertiary, fontSize = 9.5.sp)
                    }
                    if (on) {
                        Text("●", color = SunColors.Accent, fontSize = 11.sp)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Text("口令", color = SunColors.TextTertiary, fontSize = 10.sp)
            Spacer(Modifier.height(5.dp))
            SunField(password, { password = it }, "至少 8 位，建议混合大小写与符号", password = true)
            Spacer(Modifier.height(8.dp))
            Text("再输一次", color = SunColors.TextTertiary, fontSize = 10.sp)
            Spacer(Modifier.height(5.dp))
            SunField(confirm, { confirm = it }, "重复口令", password = true)
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    strength,
                    color = when {
                        password.length < 8 -> SunColors.Danger
                        password.length < 12 -> SunColors.Warning
                        else -> SunColors.Success
                    },
                    fontSize = 9.5.sp
                )
                Spacer(Modifier.width(8.dp))
                if (confirm.isNotEmpty() && !match) {
                    Text("两次输入不一致", color = SunColors.Danger, fontSize = 9.5.sp)
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                "口令无法找回：忘记口令，文件就再也解不开。加密文件在列表中会显示锁标。",
                color = SunColors.TextTertiary,
                fontSize = 9.sp
            )
        }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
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
                "加密",
                color = if (match) SunColors.Accent else SunColors.TextTertiary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(enabled = match) { onConfirm(password, alg) }
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            )
        }
    }
}

/**
 * 打开加密文件：先输口令，解开到缓存后再交给查看器。
 *
 * 解密全程流式，1 GiB 的包也不会把内存打满；成功后才把明文件交给
 * 文件列表的打开流程，失败则停在弹窗里给出原因。
 */
@Composable
fun SealOpenDialog(
    file: File,
    onDismiss: () -> Unit,
    onOpen: (File) -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val alg = remember(file) { PqSeal.algOf(file) }

    SunDialog(onDismiss = onDismiss) {
        SunDialogHeader(
            title = "解密文件",
            subtitle = alg?.let { "${it.label} · ${file.name}" } ?: file.name,
            onClose = onDismiss
        )
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            Text(
                "这个文件已加密，输入口令后解开到缓存再预览。原文件不会被修改。",
                color = SunColors.TextSecondary,
                fontSize = 10.5.sp,
                lineHeight = 16.sp
            )
            Spacer(Modifier.height(12.dp))
            SunField(password, { password = it }, "口令", password = true)
            if (error != null) {
                Spacer(Modifier.height(8.dp))
                Text(error ?: "", color = SunColors.Danger, fontSize = 10.sp, lineHeight = 15.sp)
            }
            if (busy) {
                Spacer(Modifier.height(10.dp))
                Text("正在解密…", color = SunColors.TextTertiary, fontSize = 10.5.sp)
            }
        }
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
                "解锁",
                color = if (password.isNotEmpty() && !busy) SunColors.Accent else SunColors.TextTertiary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(enabled = password.isNotEmpty() && !busy) {
                        busy = true
                        error = null
                        scope.launch {
                            val r = withContext(Dispatchers.IO) {
                                runCatching {
                                    val dir = File(context.cacheDir, "sealed").apply { mkdirs() }
                                    val stem = file.name.removeSuffix(".sunpq").ifBlank { "decrypted" }
                                    val dest = File(dir, stem)
                                    file.inputStream().use { input ->
                                        dest.outputStream().use { out ->
                                            PqSeal.open(input, out, password.toCharArray())
                                        }
                                    }
                                    // 认出解出来的其实是压缩包：给出正确后缀，才能进压缩包浏览器
                                    val head = ByteArray(4)
                                    val n = dest.inputStream().use { it.read(head) }
                                    if (n >= 4 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()) {
                                        val zip = File(dir, if (stem.endsWith(".zip", true)) stem else "$stem.zip")
                                        if (zip != dest) dest.renameTo(zip)
                                        zip
                                    } else dest
                                }
                            }
                            busy = false
                            r.onSuccess { onOpen(it) }
                                .onFailure {
                                    error = when (it) {
                                        is javax.crypto.AEADBadTagException -> "口令不正确"
                                        else -> it.message ?: "解密失败"
                                    }
                                }
                        }
                    }
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            )
        }
    }
}
