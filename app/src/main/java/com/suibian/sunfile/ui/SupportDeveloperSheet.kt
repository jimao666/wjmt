package com.suibian.sunfile.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.content.ContentValues
import android.os.Build
import android.provider.MediaStore
import android.widget.Toast
import com.suibian.sunfile.ui.theme.SunColors
import java.io.IOException

/** Recipient QR images and the Alipay destination are taken from the screenshots supplied by the user. */
private const val SUPPORT_ALIPAY_URI = "https://qr.alipay.com/fkx11939js7ey4ewkskbr7c"

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun SupportDeveloperSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selected by remember { mutableIntStateOf(0) }
    val qrResource = remember(selected) {
        context.resources.getIdentifier(if (selected == 0) "support_wechat_qr" else "support_alipay_qr", "drawable", context.packageName)
            .takeIf { it != 0 }
    }
    val qrBitmap = qrResource?.let { id -> remember(id) {
        runCatching { androidx.core.content.ContextCompat.getDrawable(context, id)?.let { drawable ->
            val bitmap = android.graphics.Bitmap.createBitmap(
                drawable.intrinsicWidth.coerceAtLeast(1), drawable.intrinsicHeight.coerceAtLeast(1), android.graphics.Bitmap.Config.ARGB_8888
            )
            val canvas = android.graphics.Canvas(bitmap)
            drawable.setBounds(0, 0, canvas.width, canvas.height)
            drawable.draw(canvas)
            bitmap.asImageBitmap()
        } }.getOrNull()
    } }
    val hasQr = qrBitmap != null

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = state,
        containerColor = SunColors.Surface4,
        contentColor = SunColors.TextPrimary,
        dragHandle = { androidx.compose.material3.BottomSheetDefaults.DragHandle(color = SunColors.TextTertiary) }
    ) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 640.dp).verticalScroll(rememberScrollState())
                .navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 12.dp),
            horizontalAlignment = Alignment.Start
        ) {
            Text("支持开发者", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = SunColors.TextPrimary)
            Spacer(Modifier.height(8.dp))
            Text(
                "WJ管理器免费无限制，没有广告。如果它对你有帮助，欢迎打赏支持；打赏自愿，赞助感谢，以此能更好的支持作者开发优秀项目。",
                fontSize = 14.sp, lineHeight = 20.sp, color = SunColors.TextSecondary
            )
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PayTab("微信", selected == 0, Modifier.weight(1f)) { selected = 0 }
                PayTab("支付宝", selected == 1, Modifier.weight(1f)) { selected = 1 }
            }
            Spacer(Modifier.height(12.dp))
            Box(
                Modifier.fillMaxWidth().height(210.dp).clip(RoundedCornerShape(20.dp))
                    .background(SunColors.Surface2),
                contentAlignment = Alignment.Center
            ) {
                if (qrBitmap != null) {
                    Image(qrBitmap, contentDescription = "${if (selected == 0) "微信" else "支付宝"}收款码", modifier = Modifier.padding(8.dp).size(194.dp))
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(18.dp)) {
                        Text("收款码暂不可用", color = SunColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "项目中尚未配置${if (selected == 0) "微信" else "支付宝"}收款码。",
                            color = SunColors.TextSecondary, fontSize = 12.sp, lineHeight = 18.sp, textAlign = TextAlign.Center
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                if (selected == 0) "先保存收款码到相册，再打开微信「扫一扫」，点右上角从相册选这张图。"
                else "可保存支付宝收款码到相册，也可直接打开支付宝付款页。",
                Modifier.fillMaxWidth(), color = SunColors.TextSecondary, fontSize = 12.sp, lineHeight = 18.sp, textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(12.dp))
            val primaryEnabled = if (selected == 0) hasQr else true
            Button(
                onClick = {
                    if (selected == 0) {
                        val saved = qrResource?.let { saveSupportQr(context, it, "jotsy-wechat-support.jpg") } == true
                        Toast.makeText(context, if (saved) "已保存到相册" else "保存失败，请检查存储权限", Toast.LENGTH_SHORT).show()
                    } else {
                        openAlipayPayment(context)
                    }
                },
                enabled = primaryEnabled,
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = RoundedCornerShape(28.dp),
                colors = ButtonDefaults.buttonColors(containerColor = SunColors.Accent, disabledContainerColor = SunColors.Surface3)
            ) {
                Text(if (selected == 1) "打开支付宝付款" else "保存到相册", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = {
                    if (selected == 0) {
                        val launch = context.packageManager.getLaunchIntentForPackage("com.tencent.mm")
                        if (launch != null) runCatching { context.startActivity(launch) }
                            .onFailure { Toast.makeText(context, "无法打开微信", Toast.LENGTH_SHORT).show() }
                        else Toast.makeText(context, "未安装微信", Toast.LENGTH_SHORT).show()
                    } else {
                        val saved = qrResource?.let { saveSupportQr(context, it, "jotsy-alipay-support.jpg") } == true
                        Toast.makeText(context, if (saved) "已保存到相册" else "保存失败，请检查存储权限", Toast.LENGTH_SHORT).show()
                    }
                },
                enabled = selected == 0 || hasQr,
                modifier = Modifier.fillMaxWidth().height(46.dp),
                shape = RoundedCornerShape(26.dp),
                border = BorderStroke(1.dp, SunColors.Hairline)
            ) { Text(if (selected == 0) "打开微信" else "保存到相册", fontSize = 14.sp, color = SunColors.Accent) }
            Spacer(Modifier.height(2.dp))
            TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) { Text("关闭", color = SunColors.TextSecondary, fontSize = 12.sp) }
        }
    }
}

@Composable
private fun PayTab(label: String, active: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = modifier.height(48.dp),
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (active) SunColors.Accent else SunColors.Surface2,
            contentColor = if (active) Color.White else SunColors.TextPrimary
        )
    ) { Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
}

private fun openAlipayPayment(context: android.content.Context) {
    val alipayDeepLink = android.net.Uri.Builder()
        .scheme("alipays")
        .authority("platformapi")
        .appendPath("startapp")
        .appendQueryParameter("appId", "20000067")
        .appendQueryParameter("url", SUPPORT_ALIPAY_URI)
        .build()
    val intents = listOf(
        android.content.Intent(android.content.Intent.ACTION_VIEW, alipayDeepLink)
            .setPackage("com.eg.android.AlipayGphone"),
        android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(SUPPORT_ALIPAY_URI))
            .setPackage("com.eg.android.AlipayGphone"),
        android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(SUPPORT_ALIPAY_URI))
    )
    for (intent in intents) {
        try {
            context.startActivity(intent)
            return
        } catch (_: android.content.ActivityNotFoundException) {
            // Try the next supported Alipay/HTTPS route.
        } catch (_: SecurityException) {
            // Some vendor builds reject an app-specific route; try the public payment URL.
        }
    }
    Toast.makeText(context, "无法打开支付宝付款页，请确认已安装并登录支付宝", Toast.LENGTH_LONG).show()
}

private fun saveSupportQr(context: android.content.Context, resourceId: Int, name: String): Boolean {
    val bitmap = android.graphics.BitmapFactory.decodeResource(context.resources, resourceId) ?: return false
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, name)
        put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Jotsy")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
    }
    var uri: android.net.Uri? = null
    return try {
        uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
        val written = resolver.openOutputStream(uri!!, "w")?.use { output ->
            bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 100, output)
        } == true
        if (!written) throw IOException("无法写入二维码图片")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            resolver.update(uri!!, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        }
        true
    } catch (_: Exception) {
        uri?.let { runCatching { resolver.delete(it, null, null) } }
        false
    } finally {
        bitmap.recycle()
    }
}
