package com.suibian.sunfile

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.suibian.sunfile.ui.theme.Mt
import com.suibian.sunfile.ui.theme.SunColors
import com.suibian.sunfile.ui.theme.pageBackground
import com.suibian.sunfile.ui.theme.SunDocumentTheme
import com.suibian.sunfile.ui.theme.SunShapes
import com.suibian.sunfile.ui.theme.ThemeMode
import com.suibian.sunfile.ui.theme.topBarBackground
import com.suibian.sunfile.util.Fmt
import com.suibian.sunfile.util.Permissions
import java.io.File

/**
 * 「用其他应用获取文件」的目标页。
 *
 * 别的应用发 ACTION_GET_CONTENT / ACTION_OPEN_DOCUMENT 时，系统会把这个
 * activity 列在候选里。这里给一个够用的文件浏览器：进目录、选文件、返回
 * FileProvider 的 content:// 地址，并授予读权限。
 */
class PickerActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val multiple = intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false)
        setContent {
            SunDocumentTheme(mode = ThemeMode.SYSTEM) {
                PickerScreen(
                    allowMultiple = multiple,
                    onCancel = { setResult(Activity.RESULT_CANCELED); finish() },
                    onPick = { files -> deliver(files) }
                )
            }
        }
    }

    private fun deliver(files: List<File>) {
        if (files.isEmpty()) {
            setResult(Activity.RESULT_CANCELED)
            finish()
            return
        }
        val uris = files.mapNotNull { f ->
            runCatching {
                FileProvider.getUriForFile(this, "$packageName.fileprovider", f)
            }.getOrNull()
        }
        if (uris.isEmpty()) {
            setResult(Activity.RESULT_CANCELED)
            finish()
            return
        }
        val data = Intent().apply {
            if (uris.size == 1) {
                setData(uris[0])
            } else {
                val clip = ClipData.newUri(contentResolver, "files", uris[0])
                uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
                clipData = clip
            }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        setResult(Activity.RESULT_OK, data)
        finish()
    }
}

@Composable
private fun PickerScreen(
    allowMultiple: Boolean,
    onCancel: () -> Unit,
    onPick: (List<File>) -> Unit
) {
    val context = LocalContext.current
    val start = remember {
        Environment.getExternalStorageDirectory()?.takeIf { it.exists() } ?: File("/")
    }
    var dir by remember { mutableStateOf(start) }
    val picked = remember { mutableStateOf<Set<File>>(emptySet()) }

    val entries = remember(dir) {
        val list = dir.listFiles()?.toList().orEmpty()
        list.filter { !it.name.startsWith(".") }
            .sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() })
    }

    Column(Modifier.fillMaxSize().pageBackground()) {
        Row(
            Modifier
                .fillMaxWidth()
                .topBarBackground()
                .statusBarsPadding()
                .height(Mt.BarHeight)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onCancel, modifier = Modifier.size(44.dp)) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    "取消",
                    tint = SunColors.OnTopBar,
                    modifier = Modifier.size(20.dp)
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    "选择一个文件",
                    color = SunColors.OnTopBar,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    dir.absolutePath,
                    color = SunColors.OnTopBarMuted,
                    fontSize = 9.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (allowMultiple && picked.value.isNotEmpty()) {
                Text(
                    "选用 ${picked.value.size} 个",
                    color = SunColors.OnTopBar,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .clip(SunShapes.Small)
                        .clickable { onPick(picked.value.toList()) }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }

        if (!Permissions.hasAllFilesAccess(context)) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(SunColors.Surface2)
                    .clickable { Permissions.openAllFilesAccessSettings(context) }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "需要「所有文件访问」权限才能浏览完整目录，点此授权",
                    color = SunColors.Warning,
                    fontSize = 11.sp
                )
            }
        }

        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            if (dir.parentFile != null) {
                item {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { dir = dir.parentFile ?: dir }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Outlined.Folder,
                            null,
                            tint = SunColors.Folder,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(12.dp))
                        Text("..", color = SunColors.TextSecondary, fontSize = 13.sp)
                    }
                }
            }
            items(entries, key = { it.absolutePath }) { f ->
                val selected = f in picked.value
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(if (selected) SunColors.Selected else androidx.compose.ui.graphics.Color.Transparent)
                        .clickable {
                            if (f.isDirectory) {
                                dir = f
                            } else if (allowMultiple) {
                                picked.value = if (selected) picked.value - f else picked.value + f
                            } else {
                                onPick(listOf(f))
                            }
                        }
                        .padding(horizontal = 16.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        if (f.isDirectory) Icons.Outlined.Folder else Icons.Outlined.Description,
                        null,
                        tint = if (f.isDirectory) SunColors.Folder else SunColors.FileName,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            f.name,
                            color = if (f.isDirectory) SunColors.TextPrimary else SunColors.FileName,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (!f.isDirectory) {
                            Text(
                                Fmt.size(f.length()),
                                color = SunColors.FileMeta,
                                fontSize = 9.5.sp
                            )
                        }
                    }
                    if (selected) {
                        Text("已选", color = SunColors.Accent, fontSize = 10.sp)
                    }
                }
            }
            item { Spacer(Modifier.height(30.dp)) }
        }
    }
}
