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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.suibian.sunfile.data.crypto.PqSeal
import com.suibian.sunfile.ui.components.SunDialog
import com.suibian.sunfile.ui.components.SunDialogHeader
import com.suibian.sunfile.ui.theme.SunColors

/**
 * 后量子加密对话框。
 *
 * 只做一件事：让用户设一个口令，然后对选中的 N 项做 FrodoKEM + AES-256-GCM
 * 封装，产出 `.sunpq`。口令强度、算法与产物后缀都写在界面上，
 * 避免「点了加密但不知道发生了什么」。
 */
@Composable
fun PqSealDialog(
    count: Int,
    onDismiss: () -> Unit,
    onConfirm: (password: String) -> Unit
) {
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    val match = password.isNotEmpty() && password == confirm
    val strength = PqSeal.strengthHint(password)

    SunDialog(onDismiss = onDismiss) {
        SunDialogHeader(
            title = "后量子加密",
            subtitle = "对 $count 项做格密码封装，输出 .sunpq",
            onClose = onDismiss
        )
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            Text(
                "FrodoKEM-640（LWE 格密码）+ AES-256-GCM。密钥由口令经 PBKDF2 派生，" +
                    "量子计算机的 Shor 算法对它无效。",
                color = SunColors.TextSecondary,
                fontSize = 10.5.sp,
                lineHeight = 16.sp
            )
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
                "口令无法找回：忘记口令，文件就再也解不开。",
                color = SunColors.TextTertiary,
                fontSize = 9.sp
            )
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
                "加密",
                color = if (match) SunColors.Accent else SunColors.TextTertiary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(enabled = match) { onConfirm(password) }
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            )
        }
    }
}
