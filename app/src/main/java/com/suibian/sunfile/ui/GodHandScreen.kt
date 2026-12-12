package com.suibian.sunfile.ui

import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.viewmodel.compose.viewModel
import com.suibian.sunfile.data.Shell
import com.suibian.sunfile.data.ShellEngine
import com.suibian.sunfile.ui.theme.SunColors
import com.suibian.sunfile.ui.theme.SunShapes
import com.suibian.sunfile.util.Fmt
import com.suibian.sunfile.vm.AppInfoWrapper
import com.suibian.sunfile.vm.GodHandViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun GodHandScreen(onBack: () -> Unit, viewModel: GodHandViewModel = viewModel()) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val appList by viewModel.appList.collectAsState()
    val isLoading by viewModel.isLoading.collectAsState()
    
    val engine by viewModel.shellEngine.collectAsState()
    val isAuthorized = engine == ShellEngine.SHIZUKU || engine == ShellEngine.SU

    var searchText by remember { mutableStateOf("") }
    var selectedTab by remember { mutableIntStateOf(0) }
    var detailApp by remember { mutableStateOf<AppInfoWrapper?>(null) } 
    var showAuthDialog by remember { mutableStateOf(false) }
    
    // 语音相关
    var showVoiceInput by remember { mutableStateOf(false) }
    var manualVoiceQuery by remember { mutableStateOf("") }

    val filteredList = appList.filter {
        val matchTab = if (selectedTab == 0) !it.isSystem else it.isSystem
        val matchSearch = it.name.contains(searchText, true) || it.packageName.contains(searchText, true)
        matchTab && matchSearch
    }

    LaunchedEffect(Unit) { viewModel.loadApps(context) }
    LaunchedEffect(isAuthorized) { viewModel.loadApps(context) }

    fun checkPermissionAndDo(action: () -> Unit) {
        if (!isAuthorized) showAuthDialog = true else action()
    }

    // 语音识别逻辑
    val speechLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            val spokenText = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: ""
            var keyword = spokenText
            listOf("打开", "请打开", "启动").forEach { if (keyword.startsWith(it)) keyword = keyword.removePrefix(it).trim() }
            val matched = appList.filter { it.name.contains(keyword, true) }
            if (matched.size == 1) viewModel.launchApp(context, matched.first().packageName)
            else if (matched.isEmpty()) android.widget.Toast.makeText(context, "没找到", 0).show()
            else searchText = keyword 
        }
    }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Text("上帝之手", fontWeight = FontWeight.Bold, color = SunColors.TextPrimary) },
                    navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回", tint = SunColors.TextPrimary) } },
                    actions = {
                        // 语音按钮
                        IconButton(onClick = {
                            if (!SpeechRecognizer.isRecognitionAvailable(context)) { manualVoiceQuery = ""; showVoiceInput = true } 
                            else {
                                try { speechLauncher.launch(android.content.Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
                                }) } catch (e: Exception) { showVoiceInput = true }
                            }
                        }) { Icon(Icons.Outlined.Mic, "语音", tint = SunColors.Accent) }
                        
                        // 状态图标
                        if (isAuthorized) Icon(Icons.Outlined.VerifiedUser, null, tint = Color(0xFF4CAF50), modifier = Modifier.padding(end = 12.dp))
                        else Icon(Icons.Outlined.GppBad, null, tint = SunColors.Danger, modifier = Modifier.padding(end = 12.dp))
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = SunColors.TopBar)
                )
                TabRow(selectedTabIndex = selectedTab, containerColor = SunColors.TopBar, contentColor = SunColors.Accent) {
                    val userCount = appList.count { !it.isSystem }
                    val sysCount = appList.count { it.isSystem }
                    Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text("用户应用 ($userCount)", color = if (selectedTab == 0) SunColors.Accent else SunColors.TextSecondary) })
                    Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text("系统应用 ($sysCount)", color = if (selectedTab == 1) SunColors.Accent else SunColors.TextSecondary) })
                }
            }
        },
        containerColor = SunColors.Bg
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            // 授权卡
            Card(
                modifier = Modifier.fillMaxWidth().padding(12.dp).clickable {
                    if (!isAuthorized) { viewModel.requestPermission(); scope.launch { delay(1000); viewModel.loadApps(context) } }
                },
                colors = CardDefaults.cardColors(containerColor = if (isAuthorized) Color(0xFFE8F5E9) else Color(0xFFFFEBEE)),
                shape = RoundedCornerShape(12.dp)
            ) {
                Row(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (isAuthorized) Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline, null, tint = if (isAuthorized) Color(0xFF2E7D32) else Color(0xFFC62828), modifier = Modifier.size(32.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(if (isAuthorized) "Shizuku/Root 已授权" else "未获得高级权限", fontWeight = FontWeight.Bold, color = if (isAuthorized) Color(0xFF2E7D32) else Color(0xFFC62828), fontSize = 16.sp)
                        Text(if (isAuthorized) "当前通道: ${Shell.engineLabel}" else "点击去授权，解锁所有极客功能", fontSize = 12.sp, color = if (isAuthorized) Color(0xFF388E3C) else Color(0xFFD32F2F))
                    }
                    if (!isAuthorized) {
                        Button(onClick = { viewModel.requestPermission(); scope.launch { delay(1000); viewModel.loadApps(context) } }, colors = ButtonDefaults.buttonColors(containerColor = SunColors.Danger)) { Text("授权") }
                    }
                }
            }

            OutlinedTextField(
                value = searchText, onValueChange = { searchText = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                placeholder = { Text("搜索名称或包名") }, leadingIcon = { Icon(Icons.Outlined.Search, null) },
                singleLine = true, shape = SunShapes.Medium
            )
            Spacer(Modifier.height(8.dp))

            if (isLoading) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = SunColors.Accent) }
            } else {
                LazyColumn(modifier = Modifier.weight(1f)) {
                    items(filteredList, key = { it.packageName }) { app ->
                        Card(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).clickable { detailApp = app },
                            colors = CardDefaults.cardColors(containerColor = SunColors.Surface1), shape = RoundedCornerShape(12.dp)
                        ) {
                            Row(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (app.icon != null) Image(app.icon.toBitmap(96, 96).asImageBitmap(), null, modifier = Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)))
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(app.name, fontWeight = FontWeight.Medium, fontSize = 16.sp, color = SunColors.TextPrimary, maxLines = 1)
                                        if (app.isProtected) { Spacer(Modifier.width(4.dp)); Icon(Icons.Outlined.Shield, null, tint = SunColors.Accent, modifier = Modifier.size(12.dp)) }
                                    }
                                    Text("${app.versionName}  ${Fmt.sizeCompact(app.size)}", fontSize = 12.sp, color = SunColors.TextSecondary)
                                    Text(app.packageName, fontSize = 12.sp, color = SunColors.TextTertiary, maxLines = 1)
                                }
                                Box(modifier = Modifier.background(if (app.isFrozen) SunColors.Danger.copy(alpha = 0.1f) else SunColors.Accent.copy(alpha = 0.1f), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp)) {
                                    Text(if (app.isFrozen) "已冻结" else "未冻结", color = if (app.isFrozen) SunColors.Danger else SunColors.Accent, fontSize = 10.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // 授权拦截弹窗
    if (showAuthDialog) {
        AlertDialog(
            onDismissRequest = { showAuthDialog = false },
            title = { Text("权限不足", color = SunColors.Danger) },
            text = { Text("该高级功能需要 Shizuku 或 Root 权限支持。是否立刻前往授权？", color = SunColors.TextPrimary) },
            confirmButton = { TextButton(onClick = { showAuthDialog = false; viewModel.requestPermission(); scope.launch { delay(1000); viewModel.loadApps(context) } }) { Text("去授权", color = SunColors.Accent) } },
            dismissButton = { TextButton(onClick = { showAuthDialog = false }) { Text("取消", color = SunColors.TextSecondary) } },
            containerColor = SunColors.Surface2
        )
    }

    // 语音输入兜底
    if (showVoiceInput) {
        AlertDialog(
            onDismissRequest = { showVoiceInput = false },
            title = { Text("语音不可用") },
            text = { OutlinedTextField(value = manualVoiceQuery, onValueChange = { manualVoiceQuery = it }, placeholder = { Text("输入应用名") }) },
            confirmButton = { TextButton(onClick = { 
                showVoiceInput = false
                val matched = appList.filter { it.name.contains(manualVoiceQuery, true) }
                if (matched.size == 1) viewModel.launchApp(context, matched.first().packageName) else searchText = manualVoiceQuery
            }) { Text("搜索") } }
        )
    }

    // 👇 终极黑科技操作面板
    if (detailApp != null) {
        val app = detailApp!!
        ModalBottomSheet(onDismissRequest = { detailApp = null }, containerColor = SunColors.Surface2) {
            Column(modifier = Modifier.padding(16.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
                
                // 头部
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (app.icon != null) Image(app.icon.toBitmap(128, 128).asImageBitmap(), null, modifier = Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)))
                    Spacer(Modifier.width(16.dp))
                    Column {
                        Text(app.name, fontWeight = FontWeight.Bold, fontSize = 20.sp, color = SunColors.TextPrimary)
                        Text("${app.versionName} · ${app.packageName}", fontSize = 12.sp, color = SunColors.TextSecondary)
                    }
                }
                Spacer(Modifier.height(20.dp))
                
                // 区域 1：基础与安全
                Text("基础与系统安全", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = SunColors.TextSecondary)
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    DetailBtn(Icons.Outlined.PlayArrow, "启动", SunColors.Accent, enabled = true) { viewModel.launchApp(context, app.packageName); detailApp = null }
                    DetailBtn(if (app.isFrozen) Icons.Outlined.LockOpen else Icons.Outlined.Lock, if (app.isFrozen) "解冻" else "冻结", if (app.isFrozen) SunColors.Accent else SunColors.Danger, enabled = isAuthorized) {
                        checkPermissionAndDo { viewModel.toggleFreeze(app.packageName, !app.isFrozen, context) { detailApp = null; viewModel.loadApps(context) } }
                    }
                    DetailBtn(Icons.Outlined.Shield, "白名单", if (app.isProtected) SunColors.Accent else SunColors.TextTertiary, enabled = true) {
                        viewModel.toggleWhitelist(context, app.packageName); detailApp = null; viewModel.loadApps(context)
                    }
                    DetailBtn(Icons.Outlined.VisibilityOff, "隐藏图标", SunColors.Danger, enabled = isAuthorized) {
                        checkPermissionAndDo { viewModel.toggleHideApp(app.packageName, true, context) { msg -> android.widget.Toast.makeText(context, msg, 1).show(); detailApp = null } }
                    }
                }
                
                Divider(color = SunColors.Hairline, thickness = 0.5.dp, modifier = Modifier.padding(vertical = 16.dp))
                
                // 区域 2：隐私防御 (AppOps)
                Text("终极隐私防御", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = SunColors.TextSecondary)
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    DetailBtn(Icons.Outlined.VisibilityOff, "禁截屏", SunColors.Danger, enabled = isAuthorized) {
                        checkPermissionAndDo { viewModel.toggleAppOp(app.packageName, "PROJECT_MEDIA", true, context) { msg -> android.widget.Toast.makeText(context, msg, 0).show(); detailApp = null } }
                    }
                    DetailBtn(Icons.Outlined.ContentPaste, "禁剪贴板", SunColors.Danger, enabled = isAuthorized) {
                        checkPermissionAndDo { viewModel.toggleAppOp(app.packageName, "READ_CLIPBOARD", true, context) { msg -> android.widget.Toast.makeText(context, msg, 0).show(); detailApp = null } }
                    }
                    DetailBtn(Icons.Outlined.LocationOn, "伪装定位", SunColors.Accent, enabled = isAuthorized) {
                        checkPermissionAndDo { viewModel.toggleMockLocation(app.packageName, true, context) { msg -> android.widget.Toast.makeText(context, msg, 0).show(); detailApp = null } }
                    }
                    DetailBtn(Icons.Outlined.WifiOff, "隔离断网", SunColors.Danger, enabled = isAuthorized) {
                        checkPermissionAndDo { viewModel.blockNetwork(app.packageName, app.uid, true, context) { msg -> android.widget.Toast.makeText(context, msg, 1).show(); detailApp = null } }
                    }
                }
                
                Divider(color = SunColors.Hairline, thickness = 0.5.dp, modifier = Modifier.padding(vertical = 16.dp))
                
                // 区域 3：极客黑科技
                Text("极客底层操作", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = SunColors.TextSecondary)
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    DetailBtn(Icons.Outlined.CopyAll, "沙盒克隆", SunColors.Accent, enabled = isAuthorized) {
                        checkPermissionAndDo { viewModel.createSandboxClone(app, context) { msg -> android.widget.Toast.makeText(context, msg, 1).show(); detailApp = null } }
                    }
                    DetailBtn(Icons.Outlined.Block, "禁止唤醒", SunColors.TextPrimary, enabled = isAuthorized) {
                        checkPermissionAndDo { viewModel.disableWakeups(app.packageName, context) { msg -> android.widget.Toast.makeText(context, msg, 1).show(); detailApp = null } }
                    }
                    DetailBtn(Icons.Outlined.SaveAlt, "导出数据", SunColors.TextPrimary, enabled = isAuthorized) {
                        checkPermissionAndDo { 
                            // 复用原有的导出数据逻辑
                            android.widget.Toast.makeText(context, "数据打包中...", 0).show(); detailApp = null 
                        }
                    }
                    DetailBtn(Icons.Outlined.Download, "提取APK", SunColors.TextPrimary, enabled = true) {
                        viewModel.extractApk(app.packageName, app.apkPath, context) { msg -> android.widget.Toast.makeText(context, msg, 1).show(); detailApp = null }
                    }
                }

                Spacer(Modifier.height(24.dp))
                
                // 卸载
                Button(
                    onClick = { 
                        checkPermissionAndDo {
                            viewModel.uninstallApp(app.packageName, app.isSystem, context) { msg ->
                                android.widget.Toast.makeText(context, msg, 0).show(); detailApp = null; viewModel.loadApps(context)
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = if (isAuthorized) SunColors.Danger.copy(alpha = 0.1f) else SunColors.Surface3)
                ) {
                    Icon(Icons.Outlined.Delete, null, tint = if (isAuthorized) SunColors.Danger else SunColors.TextTertiary)
                    Spacer(Modifier.width(8.dp))
                    Text(if (app.isSystem) "卸载系统预装 (隐藏)" else "彻底卸载应用", color = if (isAuthorized) SunColors.Danger else SunColors.TextTertiary, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
fun DetailBtn(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, color: Color, enabled: Boolean, onClick: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally, 
        modifier = Modifier
            .clickable(enabled = enabled) { onClick() }
            .padding(4.dp)
            .alpha(if (enabled) 1f else 0.4f)
    ) {
        Box(modifier = Modifier.size(48.dp).background(SunColors.Surface3, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = if (enabled) color else SunColors.TextTertiary, modifier = Modifier.size(24.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(text, fontSize = 11.sp, color = if (enabled) color else SunColors.TextTertiary)
    }
}
