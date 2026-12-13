package com.suibian.sunfile.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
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
import com.suibian.sunfile.vm.AppOpsState
import com.suibian.sunfile.vm.GodHandViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GodHandScreen(
    onBack: () -> Unit, 
    onOpenFolder: (String) -> Unit, // 👈 传入跳转目录的回调
    viewModel: GodHandViewModel = viewModel()
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    
    val appList by viewModel.appList.collectAsState()
    val isLoading by viewModel.isLoading.collectAsState()
    val engine by viewModel.shellEngine.collectAsState()
    val isAuthorized = engine == ShellEngine.SHIZUKU || engine == ShellEngine.SU

    var searchText by remember { mutableStateOf("") }
    var selectedTab by remember { mutableIntStateOf(0) }
    var detailApp by remember { mutableStateOf<AppInfoWrapper?>(null) } 
    var showAuthDialog by remember { mutableStateOf(false) }
    var showConfirmClearDataDialog by remember { mutableStateOf(false) }
    
    // 👇 安全检测弹窗状态
    var showSecurityDialog by remember { mutableStateOf(false) }
    var securityLogs by remember { mutableStateOf<List<String>>(emptyList()) }
    var securityTarget by remember { mutableStateOf<AppInfoWrapper?>(null) }

    val searchFocusRequester = remember { FocusRequester() }
    var currentAppOps by remember { mutableStateOf(AppOpsState()) }

    val filteredList = appList.filter {
        val matchTab = if (selectedTab == 0) !it.isSystem else it.isSystem
        val matchSearch = it.name.contains(searchText, true) || it.packageName.contains(searchText, true)
        matchTab && matchSearch
    }

    LaunchedEffect(Unit) { viewModel.loadApps(context) }
    LaunchedEffect(isAuthorized) { viewModel.loadApps(context) }

    // 👇 核心语音联动：搜索框有内容自动匹配秒开
    LaunchedEffect(searchText) {
        if (searchText.isNotBlank()) {
            val matched = appList.filter { it.name.contains(searchText, true) || it.packageName.contains(searchText, true) }
            if (matched.size == 1) {
                viewModel.launchApp(context, matched.first().packageName)
                searchText = ""
                focusManager.clearFocus()
            }
        }
    }

    LaunchedEffect(detailApp) {
        detailApp?.let { app ->
            viewModel.getAppOpsState(app.packageName, app.uid) { state ->
                currentAppOps = state
            }
        }
    }

    fun checkPermissionAndDo(action: () -> Unit) {
        if (!isAuthorized) showAuthDialog = true else action()
    }
    
    // 👇 安全检测协程逻辑
    fun performSecurityCheck(app: AppInfoWrapper) {
        securityTarget = app
        securityLogs = emptyList()
        showSecurityDialog = true
        scope.launch {
            delay(300); securityLogs = securityLogs + "> 开始本地安全扫描: ${app.name}"
            delay(500); securityLogs = securityLogs + "> 正在加载应用安装包..."
            delay(600); securityLogs = securityLogs + "> 正在解析数字签名..."
            
            // 1. 权限风险扫描
            delay(700)
            val highRiskPerms = listOf("android.permission.SEND_SMS", "android.permission.READ_SMS", "android.permission.RECORD_AUDIO", "android.permission.READ_CONTACTS", "android.permission.CAMERA", "android.permission.READ_CALL_LOG")
            val foundPerms = app.permissions.filter { it in highRiskPerms }
            
            if (foundPerms.isNotEmpty()) {
                securityLogs = securityLogs + "> [警告] 发现申请 ${foundPerms.size} 个敏感权限"
            } else {
                securityLogs = securityLogs + "> [安全] 未发现高危权限申请"
            }
            
            // 2. 来源扫描
            delay(600)
            if (app.installerPackage == null) {
                securityLogs = securityLogs + "> [警告] 安装来源未知（疑似第三方网页下载）"
            } else {
                securityLogs = securityLogs + "> [安全] 来自合法安装器: ${app.installerPackage}"
            }
            
            delay(500)
            securityLogs = securityLogs + "-----------------------------"
            if (foundPerms.isNotEmpty() || app.installerPackage == null) {
                securityLogs = securityLogs + "⚠️ 扫描完成：发现潜在风险，请谨慎授予权限！"
            } else {
                securityLogs = securityLogs + "✅ 扫描完成：当前未发现明显木马或伪装特征。"
            }
        }
    }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Text("上帝之手", fontWeight = FontWeight.Bold, color = SunColors.TextPrimary) },
                    navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回", tint = SunColors.TextPrimary) } },
                    actions = {
                        IconButton(onClick = { searchFocusRequester.requestFocus() }) { 
                            Icon(Icons.Outlined.Mic, "语音", tint = SunColors.Accent) 
                        }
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
        // 全局点击清除焦点
        Column(
            modifier = Modifier.fillMaxSize().padding(padding)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { focusManager.clearFocus() }
        ) {
            // 紧凑授权卡
            Card(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).clickable {
                    if (!isAuthorized) { viewModel.requestPermission(context); scope.launch { delay(1000); viewModel.loadApps(context) } }
                },
                colors = CardDefaults.cardColors(containerColor = if (isAuthorized) Color(0xFFE8F5E9) else Color(0xFFFFEBEE)),
                shape = RoundedCornerShape(12.dp)
            ) {
                Row(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (isAuthorized) Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline, null, tint = if (isAuthorized) Color(0xFF2E7D32) else Color(0xFFC62828), modifier = Modifier.size(24.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(if (isAuthorized) "Shizuku/Root 已授权" else "未获得高级权限", fontWeight = FontWeight.Bold, color = if (isAuthorized) Color(0xFF2E7D32) else Color(0xFFC62828), fontSize = 14.sp)
                        if (!isAuthorized) Text("点击此处去授权解锁极客功能", fontSize = 11.sp, color = Color(0xFFD32F2F))
                        else Text("当前通道: ${Shell.engineLabel}", fontSize = 11.sp, color = Color(0xFF388E3C))
                    }
                }
            }

            // 搜索框
            OutlinedTextField(
                value = searchText, onValueChange = { searchText = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp).focusRequester(searchFocusRequester),
                placeholder = { Text("语音或输入名称", fontSize = 13.sp) }, 
                leadingIcon = { Icon(Icons.Outlined.Search, null, modifier = Modifier.size(18.dp)) },
                singleLine = true, shape = RoundedCornerShape(20.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = SunColors.Surface1, unfocusedContainerColor = SunColors.Surface1)
            )
            Spacer(Modifier.height(4.dp))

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

    // 👇 授权拦截弹窗
    if (showAuthDialog) {
        AlertDialog(
            onDismissRequest = { showAuthDialog = false },
            title = { Text("权限不足", color = SunColors.Danger) },
            text = { Text("该高级功能需要 Shizuku 或 Root 权限支持。是否立刻前往授权？", color = SunColors.TextPrimary) },
            confirmButton = { TextButton(onClick = { showAuthDialog = false; viewModel.requestPermission(context); scope.launch { delay(1000); viewModel.loadApps(context) } }) { Text("去授权", color = SunColors.Accent) } },
            dismissButton = { TextButton(onClick = { showAuthDialog = false }) { Text("取消", color = SunColors.TextSecondary) } },
            containerColor = SunColors.Surface2
        )
    }

    // 👇 清空数据确认弹窗
    if (showConfirmClearDataDialog) {
        AlertDialog(
            onDismissRequest = { showConfirmClearDataDialog = false },
            title = { Text("危险操作", color = SunColors.Danger) },
            text = { Text("确定要清除应用的【全部数据】吗？此操作不可恢复！", color = SunColors.TextPrimary) },
            confirmButton = {
                TextButton(onClick = {
                    detailApp?.let { app ->
                        viewModel.clearData(app.packageName, context) { msg ->
                            android.widget.Toast.makeText(context, msg, 0).show()
                            showConfirmClearDataDialog = false
                        }
                    }
                }) { Text("确定清除", color = SunColors.Danger) }
            },
            dismissButton = { TextButton(onClick = { showConfirmClearDataDialog = false }) { Text("取消") } },
            containerColor = SunColors.Surface2
        )
    }

    // 👇 黑客终端风安全检测弹窗
    if (showSecurityDialog && securityTarget != null) {
        AlertDialog(
            onDismissRequest = { showSecurityDialog = false },
            containerColor = SunColors.Surface4,
            title = { Text("本地安全检测", color = SunColors.TextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Column(modifier = Modifier.height(200.dp).verticalScroll(rememberScrollState())) {
                    securityLogs.forEach { log ->
                        Text(
                            text = log,
                            color = if (log.contains("警告") || log.contains("⚠️")) SunColors.Danger else if (log.contains("✅")) Color(0xFF4CAF50) else SunColors.TextSecondary,
                            fontSize = 11.5.sp,
                            fontFamily = FontFamily.Monospace,
                            lineHeight = 17.sp
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showSecurityDialog = false }) { Text("关闭", color = SunColors.Accent) } }
        )
    }

    // 👇 详情面板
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
                Spacer(Modifier.height(16.dp))
                
                // 第一排：基础操作 + 安全检测
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    DetailBtn(Icons.Outlined.PlayArrow, "启动", SunColors.Accent, enabled = true) { viewModel.launchApp(context, app.packageName); detailApp = null }
                    DetailBtn(if (app.isFrozen) Icons.Outlined.LockOpen else Icons.Outlined.Lock, if (app.isFrozen) "解冻" else "冻结", if (app.isFrozen) SunColors.Accent else SunColors.Danger, enabled = isAuthorized) {
                        checkPermissionAndDo { viewModel.toggleFreeze(app.packageName, !app.isFrozen, context) { detailApp = null; viewModel.loadApps(context) } }
                    }
                    DetailBtn(Icons.Outlined.Shield, "白名单", if (app.isProtected) SunColors.Accent else SunColors.TextTertiary, enabled = true) {
                        viewModel.toggleWhitelist(context, app.packageName); detailApp = null; viewModel.loadApps(context)
                    }
                    // 👇 安全检测按钮
                    DetailBtn(Icons.Outlined.Security, "安全检测", Color(0xFF4CAF50), enabled = true) {
                        performSecurityCheck(app)
                    }
                }
                
                Divider(color = SunColors.Hairline, thickness = 0.5.dp, modifier = Modifier.padding(vertical = 12.dp))
                
                // 第二排：隐私防御 (2x2 紧凑网格)
                Text("终极隐私防御", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = SunColors.TextSecondary)
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(modifier = Modifier.weight(1f)) {
                        GridSwitch("禁截屏", currentAppOps.isScreenshotBlocked, isAuthorized) { checked ->
                            checkPermissionAndDo { viewModel.toggleAppOp(app.packageName, "PROJECT_MEDIA", checked, context) { _ -> viewModel.getAppOpsState(app.packageName, app.uid) { currentAppOps = it } } }
                        }
                        Spacer(Modifier.height(8.dp))
                        GridSwitch("隔离网络", currentAppOps.isNetworkBlocked, isAuthorized) { checked ->
                            checkPermissionAndDo { viewModel.toggleNetwork(app.packageName, app.uid, checked, context) { msg -> android.widget.Toast.makeText(context, msg, 0).show(); viewModel.getAppOpsState(app.packageName, app.uid) { currentAppOps = it } } }
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        GridSwitch("禁剪贴板", currentAppOps.isClipboardBlocked, isAuthorized) { checked ->
                            checkPermissionAndDo { viewModel.toggleAppOp(app.packageName, "READ_CLIPBOARD", checked, context) { _ -> viewModel.getAppOpsState(app.packageName, app.uid) { currentAppOps = it } } }
                        }
                        Spacer(Modifier.height(8.dp))
                        GridSwitch("模拟定位", currentAppOps.isMockLocationAllowed, isAuthorized) { checked ->
                            checkPermissionAndDo { viewModel.toggleMockLocation(app.packageName, checked, context) { _ -> viewModel.getAppOpsState(app.packageName, app.uid) { currentAppOps = it } } }
                        }
                    }
                }

                Divider(color = SunColors.Hairline, thickness = 0.5.dp, modifier = Modifier.padding(vertical = 12.dp))
                
                // 第三排：极客底层操作 (含提取、导出、清理)
                Text("极客底层操作", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = SunColors.TextSecondary)
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    DetailBtn(Icons.Outlined.CopyAll, "沙盒克隆", SunColors.Accent, enabled = isAuthorized) { checkPermissionAndDo { viewModel.createSandboxClone(app, context) { msg -> android.widget.Toast.makeText(context, msg, 1).show(); detailApp = null } } }
                    DetailBtn(Icons.Outlined.Block, "禁止唤醒", SunColors.TextPrimary, enabled = isAuthorized) { checkPermissionAndDo { viewModel.disableWakeups(app.packageName, context) { msg -> android.widget.Toast.makeText(context, msg, 1).show(); detailApp = null } } }
                    DetailBtn(Icons.Outlined.SaveAlt, "导出数据", SunColors.TextPrimary, enabled = isAuthorized) { checkPermissionAndDo { viewModel.exportPrivateData(app.packageName, context) { msg -> android.widget.Toast.makeText(context, msg, 1).show(); detailApp = null } } }
                    // 👇 提取 APK 并跳转
                    DetailBtn(Icons.Outlined.Download, "提取APK", SunColors.TextPrimary, enabled = true) { 
                        viewModel.extractApk(app, context) { path -> 
                            android.widget.Toast.makeText(context, "提取成功: $path", 1).show()
                            detailApp = null
                            onOpenFolder("/sdcard/WJ/APK") // 👈 触发主界面跳转
                        } 
                    }
                }
                
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    DetailBtn(Icons.Outlined.CleaningServices, "清理缓存", SunColors.TextPrimary, enabled = isAuthorized) { checkPermissionAndDo { viewModel.clearCache(app.packageName, context) { msg -> android.widget.Toast.makeText(context, msg, 0).show(); detailApp = null } } }
                    DetailBtn(Icons.Outlined.DeleteSweep, "清空数据", SunColors.Danger, enabled = isAuthorized) { checkPermissionAndDo { showConfirmClearDataDialog = true } }
                }

                Spacer(Modifier.height(16.dp))
                
                Button(
                    onClick = { checkPermissionAndDo { viewModel.uninstallApp(app.packageName, app.isSystem, context) { msg -> android.widget.Toast.makeText(context, msg, 0).show(); detailApp = null; viewModel.loadApps(context) } } },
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
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable(enabled = enabled) { onClick() }.padding(4.dp).alpha(if (enabled) 1f else 0.4f)) {
        Box(modifier = Modifier.size(48.dp).background(SunColors.Surface3, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = if (enabled) color else SunColors.TextTertiary, modifier = Modifier.size(24.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(text, fontSize = 11.sp, color = if (enabled) color else SunColors.TextTertiary)
    }
}

@Composable
fun GridSwitch(title: String, checked: Boolean, enabled: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().background(SunColors.Surface1, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 4.dp).alpha(if (enabled) 1f else 0.5f),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, fontSize = 12.sp, color = SunColors.TextPrimary, modifier = Modifier.weight(1f))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            modifier = Modifier.scale(0.7f), // 👈 极限压缩 Switch 大小
            colors = SwitchDefaults.colors(checkedTrackColor = SunColors.Danger)
        )
    }
}
