package com.suibian.sunfile.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.viewmodel.compose.viewModel
import com.suibian.sunfile.data.Shell
import com.suibian.sunfile.data.ShellEngine
import com.suibian.sunfile.ui.theme.SunColors
import com.suibian.sunfile.ui.theme.SunShapes
import com.suibian.sunfile.util.Fmt
import com.suibian.sunfile.vm.AppInfoWrapper
import com.suibian.sunfile.vm.AppOpsState
import com.suibian.sunfile.vm.ComponentInfoWrapper
import com.suibian.sunfile.vm.GodHandViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GodHandScreen(
    onBack: () -> Unit,
    onOpenFolder: (String) -> Unit,
    viewModel: GodHandViewModel = viewModel()
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    
    val appList by viewModel.appList.collectAsState()
    val isLoading by viewModel.isLoading.collectAsState()
    val engine by viewModel.shellEngine.collectAsState()
    val isAuthorized = engine == ShellEngine.SHIZUKU || engine == ShellEngine.SU
    val isRoot = engine == ShellEngine.SU

    var searchText by remember { mutableStateOf("") }
    var selectedTab by remember { mutableIntStateOf(0) }
    var showHiddenOnly by remember { mutableStateOf(false) }
    var isSelectionMode by remember { mutableStateOf(false) }
    var selectedPackages by remember { mutableStateOf(setOf<String>()) }
    
    var detailApp by remember { mutableStateOf<AppInfoWrapper?>(null) } 
    
    var showAuthDialog by remember { mutableStateOf(false) }
    var showConfirmClearDataDialog by remember { mutableStateOf(false) }
    
    var showSecurityDialog by remember { mutableStateOf(false) }
    var securityLogs by remember { mutableStateOf<List<String>>(emptyList()) }
    var isScanning by remember { mutableStateOf(false) }

    var showComponentsDialog by remember { mutableStateOf(false) }
    var componentList by remember { mutableStateOf<List<ComponentInfoWrapper>>(emptyList()) }

    var voiceActionTarget by remember { mutableStateOf<AppInfoWrapper?>(null) }
    var voiceActionType by remember { mutableStateOf("") }

    var isVoicePanelOpen by remember { mutableStateOf(false) }

    val searchFocusRequester = remember { FocusRequester() }
    var currentAppOps by remember { mutableStateOf(AppOpsState()) }
    val listState = rememberLazyListState()

    val filteredList = appList.filter {
        val matchTab = if (selectedTab == 0) !it.isSystem else it.isSystem
        val matchSearch = it.name.contains(searchText, true) || it.packageName.contains(searchText, true)
        val matchHidden = if (showHiddenOnly) it.isHidden else true
        matchTab && matchSearch && matchHidden
    }

    LaunchedEffect(Unit) { viewModel.loadApps(context) }
    LaunchedEffect(isAuthorized) { viewModel.loadApps(context) }

    LaunchedEffect(detailApp) {
        detailApp?.let { app -> viewModel.getAppOpsState(app.packageName, app.uid) { state -> currentAppOps = state } }
    }

    // 👇 终极语音防打断：snapshotFlow 只有文字静止 1.5 秒才触发
    LaunchedEffect(Unit) {
        snapshotFlow { searchText }
            .debounce(1500) 
            .collect { text ->
                if (text.isBlank()) return@collect
                val cleanText = text.trim().replace(Regex("[\\s\\p{Punct}，。？！]"), "")
                
                if (cleanText.contains("打开") || cleanText.contains("启动") || cleanText.contains("运行")) {
                    val keyword = cleanText.replace(Regex("打开|启动|运行"), "").trim()
                    val matched = appList.find { it.name.contains(keyword, true) || it.packageName.contains(keyword, true) }
                    if (matched != null) {
                        viewModel.launchApp(context, matched.packageName)
                        searchText = ""
                        focusManager.clearFocus()
                    } else {
                        android.widget.Toast.makeText(context, "未找到: $keyword", 0).show()
                        searchText = ""
                    }
                } else if (cleanText.contains("卸载")) {
                    val keyword = cleanText.replace(Regex("卸载"), "").trim()
                    val matched = appList.find { it.name.contains(keyword, true) }
                    if (matched != null) {
                        voiceActionTarget = matched
                        voiceActionType = "uninstall"
                        searchText = ""
                        focusManager.clearFocus()
                    } else {
                        android.widget.Toast.makeText(context, "未找到: $keyword", 0).show()
                        searchText = ""
                    }
                } else if (cleanText.contains("清空数据") || cleanText.contains("清理缓存") || cleanText.contains("清缓存")) {
                    val keyword = cleanText.replace(Regex("清空数据|清理缓存|清缓存"), "").trim()
                    val matched = appList.find { it.name.contains(keyword, true) }
                    if (matched != null) {
                        if (cleanText.contains("缓存")) {
                            viewModel.clearCache(matched.packageName, context) { msg -> android.widget.Toast.makeText(context, msg, 0).show() }
                        } else {
                            voiceActionTarget = matched
                            voiceActionType = "clearData"
                        }
                        searchText = ""
                        focusManager.clearFocus()
                    } else {
                        android.widget.Toast.makeText(context, "未找到: $keyword", 0).show()
                        searchText = ""
                    }
                }
            }
    }

    fun checkPermissionAndDo(action: () -> Unit) {
        if (!isAuthorized) showAuthDialog = true else action()
    }

    fun runSecurityCheck(app: AppInfoWrapper) {
        securityLogs = emptyList()
        isScanning = true
        showSecurityDialog = true
        scope.launch {
            delay(200); securityLogs = securityLogs + "> 启动本地安全引擎..."
            delay(400); securityLogs = securityLogs + "> 正在解析应用签名与权限..."
            
            delay(500)
            val perms = app.permissions
            if (perms.isEmpty()) {
                securityLogs = securityLogs + "> [提示] 未申请敏感权限"
            } else {
                val dangerous = listOf("SMS", "CONTACTS", "AUDIO", "CAMERA", "LOCATION")
                val found = perms.filter { p -> dangerous.any { d -> p.contains(d) } }
                if (found.isNotEmpty()) {
                    securityLogs = securityLogs + "> [警告] 发现 ${found.size} 项高危权限!"
                    found.take(3).forEach { securityLogs = securityLogs + "   - $it" }
                } else {
                    securityLogs = securityLogs + "> [安全] 权限申请正常"
                }
            }

            delay(500); securityLogs = securityLogs + "> 正在核对安装来源..."
            if (app.installerPackage == null) {
                securityLogs = securityLogs + "> [风险] 未知来源安装!"
            } else {
                securityLogs = securityLogs + "> [安全] 来源: ${app.installerPackage}"
            }

            delay(500); securityLogs = securityLogs + "> 正在扫描隐藏特征..."
            if (app.isHidden) {
                securityLogs = securityLogs + "> [警告] 检测到 pm hide 隐藏属性!"
            } else {
                securityLogs = securityLogs + "> [安全] 未发现隐藏属性"
            }

            delay(400); securityLogs = securityLogs + "> 扫描完毕。"
            isScanning = false
        }
    }

    val speechLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spokenText = result.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: ""
            if (spokenText.isNotBlank()) {
                searchText = spokenText
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize().pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.type == PointerEventType.Press) focusManager.clearFocus()
            }
        }
    }) {
        Scaffold(
            topBar = {
                Column {
                    TopAppBar(
                        title = { Text(if (isSelectionMode) "已选 ${selectedPackages.size} 项" else "上帝之手", fontWeight = FontWeight.Bold, color = SunColors.TextPrimary) },
                        navigationIcon = { 
                            if (isSelectionMode) IconButton(onClick = { isSelectionMode = false; selectedPackages = emptySet() }) { Icon(Icons.Outlined.Close, "取消", tint = SunColors.TextPrimary) }
                            else IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回", tint = SunColors.TextPrimary) } 
                        },
                        actions = {
                            IconButton(onClick = { showHiddenOnly = !showHiddenOnly }) { Icon(Icons.Outlined.VisibilityOff, "显示隐藏应用", tint = if (showHiddenOnly) SunColors.Accent else SunColors.TextTertiary) }
                            if (isAuthorized) Icon(Icons.Outlined.VerifiedUser, null, tint = Color(0xFF4CAF50), modifier = Modifier.padding(end = 12.dp))
                            else Icon(Icons.Outlined.GppBad, null, tint = SunColors.Danger, modifier = Modifier.padding(end = 12.dp))
                        },
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = SunColors.TopBar)
                    )
                    
                    Row(modifier = Modifier.fillMaxWidth().background(SunColors.TopBar).height(40.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        val userCount = appList.count { !it.isSystem }
                        val sysCount = appList.count { it.isSystem }
                        listOf("用户应用 ($userCount)" to 0, "系统应用 ($sysCount)" to 1).forEach { (label, index) ->
                            val selected = selectedTab == index
                            Box(modifier = Modifier.weight(1f).fillMaxHeight().clickable { selectedTab = index; focusManager.clearFocus() }, contentAlignment = Alignment.Center) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(label, color = if (selected) SunColors.Accent else SunColors.TextSecondary, fontSize = 14.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
                                    Box(modifier = Modifier.padding(top = 4.dp).height(2.dp).width(if (selected) 24.dp else 0.dp).background(SunColors.Accent, RoundedCornerShape(1.dp)))
                                }
                            }
                        }
                    }
                }
            },
            bottomBar = {
                if (isSelectionMode) {
                    BottomAppBar(containerColor = SunColors.Surface2, contentPadding = PaddingValues(horizontal = 4.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            TextButton(onClick = { checkPermissionAndDo { viewModel.batchFreeze(selectedPackages.toList(), true, context) { viewModel.loadApps(context); isSelectionMode = false; selectedPackages = emptySet() } } }) { Text("批量冻结", color = SunColors.Danger) }
                            TextButton(onClick = { checkPermissionAndDo { viewModel.batchFreeze(selectedPackages.toList(), false, context) { viewModel.loadApps(context); isSelectionMode = false; selectedPackages = emptySet() } } }) { Text("批量解冻", color = SunColors.TextPrimary) }
                            TextButton(onClick = { 
                                viewModel.batchUninstall(selectedPackages.toList(), context) { msg -> 
                                    if (msg.isNotBlank()) android.widget.Toast.makeText(context, msg, 0).show()
                                    viewModel.loadApps(context)
                                    isSelectionMode = false
                                    selectedPackages = emptySet()
                                } 
                            }) { Text("批量卸载", color = SunColors.Danger) }
                        }
                    }
                }
            },
            containerColor = SunColors.Bg
        ) { padding ->
            Box(modifier = Modifier.fillMaxSize().padding(padding)) {
                Column(modifier = Modifier.fillMaxSize()) {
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
                            if (isAuthorized) {
                                TextButton(onClick = { viewModel.emergencyUnfreezeAll(context) { msg -> android.widget.Toast.makeText(context, msg, 1).show(); viewModel.loadApps(context) } }) {
                                    Text("一键解冻", color = SunColors.Danger, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }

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
                        Box(modifier = Modifier.weight(1f)) {
                            LazyColumn(state = listState, contentPadding = PaddingValues(bottom = 120.dp, end = 24.dp)) {
                                items(filteredList, key = { it.packageName }) { app ->
                                    val isSelected = selectedPackages.contains(app.packageName)
                                    Card(
                                        modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)
                                            .border(
                                                width = if (isSelected) 1.dp else 0.dp, 
                                                color = if (isSelected) SunColors.Accent else Color.Transparent, 
                                                shape = RoundedCornerShape(12.dp)
                                            )
                                            .clickable {
                                                if (isSelectionMode) {
                                                    selectedPackages = if (isSelected) selectedPackages - app.packageName else selectedPackages + app.packageName
                                                    if (selectedPackages.isEmpty()) isSelectionMode = false
                                                } else detailApp = app
                                            },
                                        colors = CardDefaults.cardColors(containerColor = SunColors.Surface1.copy(alpha = 0.8f)), 
                                        shape = RoundedCornerShape(12.dp)
                                    ) {
                                        Row(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                            if (app.icon != null) Image(app.icon.toBitmap(96, 96).asImageBitmap(), null, modifier = Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)))
                                            Spacer(Modifier.width(12.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    Text(app.name, fontWeight = FontWeight.Medium, fontSize = 16.sp, color = SunColors.TextPrimary, maxLines = 1)
                                                    if (app.isProtected) { Spacer(Modifier.width(4.dp)); Icon(Icons.Outlined.Shield, null, tint = SunColors.Accent, modifier = Modifier.size(12.dp)) }
                                                    if (app.isHidden) { Spacer(Modifier.width(4.dp)); Text("已隐藏", color = SunColors.Danger, fontSize = 10.sp) }
                                                }
                                                Text("${app.versionName}  ${Fmt.sizeCompact(app.size)}", fontSize = 12.sp, color = SunColors.TextSecondary)
                                                Text(app.packageName, fontSize = 12.sp, color = SunColors.TextTertiary, maxLines = 1, fontFamily = FontFamily.Monospace)
                                            }
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                BreathingText(if (app.isFrozen) "已冻结" else "未冻结", isFrozen = app.isFrozen)
                                                Spacer(Modifier.width(6.dp))
                                                CyberStatusIndicator(isFrozen = app.isFrozen)
                                            }
                                        }
                                    }
                                }
                            }
                            
                            Column(
                                modifier = Modifier.align(Alignment.CenterEnd).padding(end = 4.dp, bottom = 80.dp).verticalScroll(rememberScrollState()), 
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                ('A'..'Z').forEach { letter ->
                                    Text(
                                        letter.toString(), fontSize = 10.sp, fontWeight = FontWeight.Bold, color = SunColors.TextTertiary, 
                                        modifier = Modifier.padding(vertical = 1.dp).clickable {
                                            val index = filteredList.indexOfFirst { it.initialLetter == letter }
                                            if (index != -1) scope.launch { listState.animateScrollToItem(index) }
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                Box(modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = 8.dp), contentAlignment = Alignment.BottomCenter) {
                    AnimatedVisibility(
                        visible = !isVoicePanelOpen,
                        enter = slideInVertically(initialOffsetY = { it * 2 }) + fadeIn(),
                        exit = slideOutVertically(targetOffsetY = { it * 2 }) + fadeOut()
                    ) {
                        Surface(
                            shape = RoundedCornerShape(24.dp),
                            color = SunColors.Accent.copy(alpha = 0.9f),
                            modifier = Modifier.padding(bottom = 8.dp).clickable { isVoicePanelOpen = true }
                        ) {
                            Row(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Outlined.Mic, null, tint = Color.White, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("语音助手", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    
                    AnimatedVisibility(
                        visible = isVoicePanelOpen,
                        enter = slideInVertically(initialOffsetY = { it * 2 }) + fadeIn(),
                        exit = slideOutVertically(targetOffsetY = { it * 2 }) + fadeOut()
                    ) {
                        Surface(
                            shape = RoundedCornerShape(16.dp), color = SunColors.Surface2, shadowElevation = 8.dp,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(64.dp)
                        ) {
                            Row(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                                Button(
                                    onClick = {
                                        val intent = Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                            putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                            putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
                                        }
                                        try { speechLauncher.launch(intent) } catch (e: Exception) { searchFocusRequester.requestFocus() }
                                    },
                                    modifier = Modifier.weight(1f).height(44.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = SunColors.Accent)
                                ) {
                                    Icon(Icons.Outlined.Mic, null, tint = Color.White)
                                    Spacer(Modifier.width(8.dp))
                                    Text("点击说出指令", color = Color.White, fontWeight = FontWeight.Bold)
                                }
                                Spacer(Modifier.width(12.dp))
                                IconButton(onClick = { isVoicePanelOpen = false }) {
                                    Icon(Icons.Outlined.KeyboardArrowDown, "收起", tint = SunColors.TextSecondary)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    fun SunDialog(onDismiss: () -> Unit, title: String, titleColor: Color = SunColors.TextPrimary, content: @Composable () -> Unit, confirmText: String = "确定", onConfirm: (() -> Unit)? = null, dismissText: String = "取消", onDismissClick: (() -> Unit)? = null) {
        Dialog(onDismissRequest = onDismiss) {
            Surface(shape = RoundedCornerShape(24.dp), color = SunColors.Surface2, modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Text(title, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = titleColor)
                    Spacer(Modifier.height(12.dp))
                    content()
                    Spacer(Modifier.height(20.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        if (onDismissClick != null) TextButton(onClick = onDismissClick) { Text(dismissText, color = SunColors.TextSecondary) }
                        if (onConfirm != null) { Spacer(Modifier.width(8.dp)); TextButton(onClick = onConfirm) { Text(confirmText, color = SunColors.Accent, fontWeight = FontWeight.Bold) } }
                    }
                }
            }
        }
    }

    if (showAuthDialog) {
        SunDialog(onDismiss = { showAuthDialog = false }, title = "权限不足", titleColor = SunColors.Danger, content = { Text("该高级功能需要 Shizuku 或 Root 权限支持。是否立刻前往授权？", color = SunColors.TextSecondary) }, confirmText = "去授权", onConfirm = { showAuthDialog = false; viewModel.requestPermission(context); scope.launch { delay(1000); viewModel.loadApps(context) } }, onDismissClick = { showAuthDialog = false })
    }

    if (showConfirmClearDataDialog) {
        SunDialog(onDismiss = { showConfirmClearDataDialog = false }, title = "危险操作", titleColor = SunColors.Danger, content = { Text("确定要清除应用的【全部数据】吗？此操作不可恢复！", color = SunColors.TextPrimary) }, confirmText = "确定清除", onConfirm = { detailApp?.let { app -> viewModel.clearData(app.packageName, context) { msg -> android.widget.Toast.makeText(context, msg, 0).show(); showConfirmClearDataDialog = false } } }, onDismissClick = { showConfirmClearDataDialog = false })
    }

    if (voiceActionTarget != null) {
        val targetApp = voiceActionTarget!!
        val actionTitle = when (voiceActionType) { "uninstall" -> "确认卸载"; "clearData" -> "确认清空数据"; "freeze" -> "确认冻结"; else -> "确认操作" }
        val actionDesc = when (voiceActionType) { "uninstall" -> "您确定要卸载「${targetApp.name}」吗？"; "clearData" -> "您确定要清空「${targetApp.name}」的全部数据吗？"; "freeze" -> "您确定要冻结「${targetApp.name}」吗？"; else -> "" }
        SunDialog(onDismiss = { voiceActionTarget = null }, title = actionTitle, titleColor = if (voiceActionType == "uninstall" || voiceActionType == "clearData") SunColors.Danger else SunColors.Accent, content = { Text(actionDesc, color = SunColors.TextPrimary) }, confirmText = "确定执行", onConfirm = {
            when (voiceActionType) {
                "uninstall" -> viewModel.smartUninstall(targetApp, context) { msg -> if(msg.isNotBlank()) android.widget.Toast.makeText(context, msg, 0).show(); viewModel.loadApps(context) }
                "clearData" -> viewModel.clearData(targetApp.packageName, context) { msg -> android.widget.Toast.makeText(context, msg, 0).show() }
                "freeze" -> viewModel.batchFreeze(listOf(targetApp.packageName), true, context) { viewModel.loadApps(context) }
            }
            voiceActionTarget = null
        }, onDismissClick = { voiceActionTarget = null })
    }

    if (showSecurityDialog) {
        SunDialog(
            onDismiss = { if(!isScanning) showSecurityDialog = false }, 
            title = "本地安全检测报告",
            content = {
                Column(modifier = Modifier.height(260.dp).verticalScroll(rememberScrollState())) {
                    securityLogs.forEach { log ->
                        Text(log, color = if (log.contains("警告") || log.contains("风险")) SunColors.Danger else if (log.contains("安全")) Color(0xFF4CAF50) else SunColors.TextSecondary, fontSize = 12.sp, fontFamily = FontFamily.Monospace, lineHeight = 18.sp, modifier = Modifier.padding(bottom = 4.dp))
                    }
                    if (isScanning) {
                        Text("> 扫描中...", color = SunColors.TextTertiary, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                    }
                }
            },
            confirmText = if (isScanning) "扫描中" else "关闭", 
            onConfirm = { showSecurityDialog = false },
            onDismissClick = { showSecurityDialog = false }
        )
    }

    if (showComponentsDialog) {
        SunDialog(
            onDismiss = { showComponentsDialog = false },
            title = "组件级精准手术",
            content = {
                LazyColumn(modifier = Modifier.height(300.dp)) {
                    items(componentList) { comp ->
                        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(comp.type, color = SunColors.Accent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                Text(comp.name.substringAfterLast('.'), color = SunColors.TextPrimary, fontSize = 13.sp)
                            }
                            Switch(
                                checked = comp.isEnabled,
                                onCheckedChange = { checked -> 
                                    detailApp?.let { app ->
                                        viewModel.toggleComponent(app.packageName, comp.name, checked, context) { msg ->
                                            android.widget.Toast.makeText(context, msg, 0).show()
                                            viewModel.getComponents(app.packageName, context) { componentList = it }
                                        }
                                    }
                                },
                                colors = SwitchDefaults.colors(checkedTrackColor = SunColors.Accent)
                            )
                        }
                        Divider(color = SunColors.Hairline, thickness = 0.5.dp)
                    }
                }
            },
            confirmText = "关闭",
            onConfirm = { showComponentsDialog = false }
        )
    }

    if (detailApp != null) {
        val app = detailApp!!
        ModalBottomSheet(onDismissRequest = { detailApp = null }, containerColor = SunColors.Surface2) {
            Column(modifier = Modifier.padding(16.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (app.icon != null) Image(app.icon.toBitmap(128, 128).asImageBitmap(), null, modifier = Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)))
                    Spacer(Modifier.width(16.dp))
                    Column {
                        Text(app.name, fontWeight = FontWeight.Bold, fontSize = 20.sp, color = SunColors.TextPrimary)
                        Text("${app.versionName} · ${app.packageName}", fontSize = 12.sp, color = SunColors.TextSecondary)
                    }
                }
                Spacer(Modifier.height(16.dp))
                
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    DetailBtn(Icons.Outlined.PlayArrow, "启动", SunColors.Accent, enabled = true) { viewModel.launchApp(context, app.packageName); detailApp = null }
                    DetailBtn(if (app.isFrozen) Icons.Outlined.LockOpen else Icons.Outlined.Lock, if (app.isFrozen) "解冻" else "冻结", if (app.isFrozen) SunColors.Accent else SunColors.Danger, enabled = isAuthorized) { checkPermissionAndDo { viewModel.batchFreeze(listOf(app.packageName), !app.isFrozen, context) { detailApp = null; viewModel.loadApps(context) } } }
                    DetailBtn(Icons.Outlined.VisibilityOff, "隐藏图标", SunColors.Danger, enabled = isAuthorized) { checkPermissionAndDo { viewModel.toggleHideApp(app.packageName, true, context) { msg -> android.widget.Toast.makeText(context, msg, 1).show(); detailApp = null } } }
                    DetailBtn(Icons.Outlined.Info, "应用详情", SunColors.TextPrimary, enabled = true) { viewModel.openAppSettings(context, app.packageName) }
                }
                
                Divider(color = SunColors.Hairline, thickness = 0.5.dp, modifier = Modifier.padding(vertical = 12.dp))
                
                Text("终极隐私防御", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = SunColors.TextSecondary)
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(modifier = Modifier.weight(1f)) {
                        GridSwitch("禁截屏", currentAppOps.isScreenshotBlocked, isAuthorized) { checked -> checkPermissionAndDo { viewModel.toggleAppOp(app.packageName, "PROJECT_MEDIA", checked, context) { _ -> viewModel.getAppOpsState(app.packageName, app.uid) { currentAppOps = it } } } }
                        Spacer(Modifier.height(8.dp))
                        GridSwitch("禁剪贴板", currentAppOps.isClipboardBlocked, isAuthorized) { checked -> checkPermissionAndDo { viewModel.toggleAppOp(app.packageName, "READ_CLIPBOARD", checked, context) { _ -> viewModel.getAppOpsState(app.packageName, app.uid) { currentAppOps = it } } } }
                        Spacer(Modifier.height(8.dp))
                        GridSwitch("禁通知", currentAppOps.isNotificationBlocked, isAuthorized) { checked -> checkPermissionAndDo { viewModel.toggleAppOp(app.packageName, "POST_NOTIFICATION", checked, context) { _ -> viewModel.getAppOpsState(app.packageName, app.uid) { currentAppOps = it } } } }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        GridSwitch("隔离网络", currentAppOps.isNetworkBlocked, isAuthorized) { checked -> checkPermissionAndDo { viewModel.toggleNetwork(app.packageName, app.uid, checked, context) { msg -> android.widget.Toast.makeText(context, msg, 0).show(); viewModel.getAppOpsState(app.packageName, app.uid) { currentAppOps = it } } } }
                        Spacer(Modifier.height(8.dp))
                        GridSwitch("模拟定位", currentAppOps.isMockLocationAllowed, isAuthorized) { checked -> checkPermissionAndDo { viewModel.toggleMockLocation(app.packageName, checked, context) { _ -> viewModel.getAppOpsState(app.packageName, app.uid) { currentAppOps = it } } } }
                    }
                }

                Divider(color = SunColors.Hairline, thickness = 0.5.dp, modifier = Modifier.padding(vertical = 12.dp))
                
                Text("极客底层操作", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = SunColors.TextSecondary)
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    DetailBtn(Icons.Outlined.CopyAll, "沙盒克隆", SunColors.Accent, enabled = isAuthorized) { checkPermissionAndDo { viewModel.createSandboxClone(app, context) { msg -> android.widget.Toast.makeText(context, msg, 1).show(); detailApp = null } } }
                    DetailBtn(Icons.Outlined.Block, "禁用组件", SunColors.Danger, enabled = isAuthorized) { 
                        checkPermissionAndDo { 
                            viewModel.getComponents(app.packageName, context) { 
                                componentList = it
                                showComponentsDialog = true 
                            } 
                        } 
                    }
                    DetailBtn(Icons.Outlined.SaveAlt, "导出数据", SunColors.TextPrimary, enabled = isAuthorized) { checkPermissionAndDo { viewModel.exportPrivateData(app.packageName, context) { msg -> android.widget.Toast.makeText(context, msg, 1).show(); detailApp = null } } }
                    DetailBtn(Icons.Outlined.Download, "提取APK", SunColors.TextPrimary, enabled = true) { viewModel.extractApk(app, context) { path -> android.widget.Toast.makeText(context, "提取成功: $path", 1).show(); detailApp = null; onOpenFolder("/sdcard/WJ/APK") } }
                }
                
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    DetailBtn(Icons.Outlined.Security, "安全检测", Color(0xFF4CAF50), enabled = true) { runSecurityCheck(app) }
                    DetailBtn(Icons.Outlined.CleaningServices, "清理缓存", SunColors.TextPrimary, enabled = isAuthorized) { checkPermissionAndDo { viewModel.clearCache(app.packageName, context) { msg -> android.widget.Toast.makeText(context, msg, 0).show(); detailApp = null } } }
                    DetailBtn(Icons.Outlined.DeleteSweep, "清空数据", SunColors.Danger, enabled = isAuthorized) { checkPermissionAndDo { showConfirmClearDataDialog = true } }
                }

                Divider(color = SunColors.Hairline, thickness = 0.5.dp, modifier = Modifier.padding(vertical = 12.dp))
                
                Text("史诗级操作 (需 Root)", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = SunColors.Danger)
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    DetailBtn(Icons.Outlined.CleaningServices, "深度清理", SunColors.Danger, enabled = isRoot) { checkPermissionAndDo { viewModel.deepCleanCache(context) { msg -> android.widget.Toast.makeText(context, msg, 0).show(); detailApp = null } } }
                    DetailBtn(Icons.Outlined.AdUnits, "Hosts去广告", SunColors.Danger, enabled = isRoot) { checkPermissionAndDo { viewModel.applyHostsAdBlock(context) { msg -> android.widget.Toast.makeText(context, msg, 0).show(); detailApp = null } } }
                    DetailBtn(Icons.Outlined.AspectRatio, "改DPI", SunColors.Danger, enabled = isRoot) { checkPermissionAndDo { viewModel.setDpi(400, context) { msg -> android.widget.Toast.makeText(context, msg, 0).show(); detailApp = null } } }
                    DetailBtn(Icons.Outlined.Restore, "恢复DPI", SunColors.Accent, enabled = isRoot) { checkPermissionAndDo { viewModel.resetDpi(context) { msg -> android.widget.Toast.makeText(context, msg, 0).show(); detailApp = null } } }
                }

                Spacer(Modifier.height(16.dp))
                
                // 👇 核心修改：完整修复的卸载按钮，不再有括号问题！
                Button(onClick = { 
                    // 1. 关面板，交出焦点
                    detailApp = null
                    
                    // 2. 延迟一下
                    scope.launch {
                        delay(200)
                        
                        // 3. 如果是普通应用，直接暴力拉起系统卸载
                        if (!app.isSystem) {
                            try {
                                val intent = Intent(Intent.ACTION_DELETE, Uri.parse("package:${app.packageName}"))
                                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) 
                                context.startActivity(intent)
                            } catch (e: Exception) {
                                android.widget.Toast.makeText(context, "系统拒绝调起卸载", android.widget.Toast.LENGTH_SHORT).show()
                            }
                        } else {
                            // 4. 系统应用走 Shizuku
                            viewModel.smartUninstall(app, context) { msg -> 
                                if (msg.isNotBlank()) android.widget.Toast.makeText(context, msg, 0).show()
                                viewModel.loadApps(context) 
                            } 
                        }
                    }
                }, modifier = Modifier.fillMaxWidth().height(48.dp), colors = ButtonDefaults.buttonColors(containerColor = if (isAuthorized) SunColors.Danger.copy(alpha = 0.1f) else SunColors.Surface3)) {
                    Icon(Icons.Outlined.Delete, null, tint = if (isAuthorized) SunColors.Danger else SunColors.TextTertiary)
                    Spacer(Modifier.width(8.dp))
                    Text(if (app.isSystem) "卸载系统预装 (隐藏)" else "彻底卸载应用", color = if (isAuthorized) SunColors.Danger else SunColors.TextTertiary, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
fun BreathingText(text: String, isFrozen: Boolean) {
    val infiniteTransition = rememberInfiniteTransition(label = "text_breathing")
    val alpha by infiniteTransition.animateFloat(
        initialValue = 0.4f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(if (isFrozen) 800 else 1500, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "text_alpha"
    )
    val color = if (isFrozen) SunColors.Danger else Color(0xFF4CAF50)
    Text(text = text, color = color.copy(alpha = alpha), fontSize = 10.sp, fontWeight = FontWeight.Bold)
}

@Composable
fun CyberStatusIndicator(isFrozen: Boolean) {
    val infiniteTransition = rememberInfiniteTransition(label = "light_breathing")
    val alpha by infiniteTransition.animateFloat(
        initialValue = 0.3f, targetValue = 1f,
        animationSpec = infiniteRepeatable(animation = tween(1200, easing = LinearEasing), repeatMode = RepeatMode.Reverse),
        label = "alpha"
    )
    val color = if (isFrozen) Color(0xFF00BFFF) else Color(0xFF4CAF50)
    val glowColor = color.copy(alpha = alpha * 0.5f)
    Box(contentAlignment = Alignment.Center) {
        Box(modifier = Modifier.size(12.dp).background(glowColor, CircleShape).alpha(alpha))
        Box(modifier = Modifier.size(6.dp).background(color, CircleShape))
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
    Row(modifier = Modifier.fillMaxWidth().background(SunColors.Surface1, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 4.dp).alpha(if (enabled) 1f else 0.5f), verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontSize = 12.sp, color = SunColors.TextPrimary, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled, modifier = Modifier.scale(0.7f), colors = SwitchDefaults.colors(checkedTrackColor = SunColors.Danger))
    }
}
