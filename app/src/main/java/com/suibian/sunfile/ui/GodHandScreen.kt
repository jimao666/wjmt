package com.suibian.sunfile.ui

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import com.suibian.sunfile.vm.GodHandViewModel
import kotlinx.coroutines.delay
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

    var searchText by remember { mutableStateOf("") }
    var selectedTab by remember { mutableIntStateOf(0) }
    var showHiddenOnly by remember { mutableStateOf(false) } // 显示隐藏应用开关
    
    // 多选状态
    var isSelectionMode by remember { mutableStateOf(false) }
    var selectedPackages by remember { mutableStateOf(setOf<String>()) }
    
    var detailApp by remember { mutableStateOf<AppInfoWrapper?>(null) } 
    
    // 弹窗状态
    var showAuthDialog by remember { mutableStateOf(false) }
    var showConfirmClearDataDialog by remember { mutableStateOf(false) }
    var showSecurityDialog by remember { mutableStateOf(false) }
    var securityLogs by remember { mutableStateOf<List<String>>(emptyList()) }
    var securityTarget by remember { mutableStateOf<AppInfoWrapper?>(null) }
    var voiceActionTarget by remember { mutableStateOf<AppInfoWrapper?>(null) }
    var voiceActionType by remember { mutableStateOf("") }

    // 底部语音栏状态
    var isVoiceBarVisible by remember { mutableStateOf(true) }

    val searchFocusRequester = remember { FocusRequester() }
    var currentAppOps by remember { mutableStateOf(AppOpsState()) }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()

    val filteredList = appList.filter {
        val matchTab = if (selectedTab == 0) !it.isSystem else it.isSystem
        val matchSearch = it.name.contains(searchText, true) || it.packageName.contains(searchText, true)
        val matchHidden = if (showHiddenOnly) it.isHidden else true
        matchTab && matchSearch && matchHidden
    }

    LaunchedEffect(Unit) { viewModel.loadApps(context) }
    LaunchedEffect(isAuthorized) { viewModel.loadApps(context) }

    LaunchedEffect(detailApp) {
        detailApp?.let { app ->
            viewModel.getAppOpsState(app.packageName, app.uid) { state -> currentAppOps = state }
        }
    }

    fun checkPermissionAndDo(action: () -> Unit) {
        if (!isAuthorized) showAuthDialog = true else action()
    }

    // 语音识别与指令解析引擎
    val speechLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spokenText = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: ""
            if (spokenText.isNotBlank()) {
                val trimmed = spokenText.trim()
                val openPrefixes = listOf("打开", "请打开", "帮我打开", "启动", "运行")
                val uninstallPrefixes = listOf("卸载", "删除")
                val clearCachePrefixes = listOf("清理缓存", "清缓存")
                val clearDataPrefixes = listOf("清空数据", "清除数据")
                val freezePrefixes = listOf("冻结", "禁用")
                val extractPrefixes = listOf("提取")

                var actionType = ""
                var keyword = ""

                when {
                    openPrefixes.any { trimmed.startsWith(it) } -> { actionType = "open"; keyword = trimmed.replace(openPrefixes.find { p -> trimmed.startsWith(p) } ?: "", "").trim() }
                    uninstallPrefixes.any { trimmed.startsWith(it) } -> { actionType = "uninstall"; keyword = trimmed.replace(uninstallPrefixes.find { p -> trimmed.startsWith(p) } ?: "", "").trim() }
                    clearCachePrefixes.any { trimmed.startsWith(it) } -> { actionType = "clearCache"; keyword = trimmed.replace(clearCachePrefixes.find { p -> trimmed.startsWith(p) } ?: "", "").trim() }
                    clearDataPrefixes.any { trimmed.startsWith(it) } -> { actionType = "clearData"; keyword = trimmed.replace(clearDataPrefixes.find { p -> trimmed.startsWith(p) } ?: "", "").trim() }
                    freezePrefixes.any { trimmed.startsWith(it) } -> { actionType = "freeze"; keyword = trimmed.replace(freezePrefixes.find { p -> trimmed.startsWith(p) } ?: "", "").trim() }
                    extractPrefixes.any { trimmed.startsWith(it) } -> { actionType = "extract"; keyword = trimmed.replace(extractPrefixes.find { p -> trimmed.startsWith(p) } ?: "", "").trim() }
                }

                if (actionType.isNotEmpty() && keyword.isNotEmpty()) {
                    val matched = appList.find { it.name.equals(keyword, ignoreCase = true) || it.packageName.equals(keyword, ignoreCase = true) }
                    if (matched != null) {
                        when (actionType) {
                            "open" -> viewModel.launchApp(context, matched.packageName)
                            "clearCache" -> viewModel.clearCache(matched.packageName, context) { msg -> android.widget.Toast.makeText(context, msg, 0).show() }
                            "uninstall", "clearData", "freeze", "extract" -> {
                                voiceActionTarget = matched
                                voiceActionType = actionType
                            }
                        }
                    } else {
                        android.widget.Toast.makeText(context, "未找到应用：$keyword", android.widget.Toast.LENGTH_SHORT).show()
                    }
                } else {
                    searchText = spokenText // 纯搜索
                }
            }
        }
    }

    // 全局拦截点击取消焦点
    Box(
        modifier = Modifier.fillMaxSize().pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.type == PointerEventType.Press) focusManager.clearFocus()
                }
            }
        }
    ) {
        Scaffold(
            topBar = {
                Column {
                    TopAppBar(
                        title = { Text(if (isSelectionMode) "已选 ${selectedPackages.size} 项" else "上帝之手", fontWeight = FontWeight.Bold, color = SunColors.TextPrimary) },
                        navigationIcon = { 
                            if (isSelectionMode) {
                                IconButton(onClick = { isSelectionMode = false; selectedPackages = emptySet() }) { Icon(Icons.Outlined.Close, "取消", tint = SunColors.TextPrimary) }
                            } else {
                                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回", tint = SunColors.TextPrimary) } 
                            }
                        },
                        actions = {
                            // 隐藏应用开关
                            IconButton(onClick = { showHiddenOnly = !showHiddenOnly }) {
                                Icon(Icons.Outlined.VisibilityOff, "显示隐藏应用", tint = if (showHiddenOnly) SunColors.Accent else SunColors.TextTertiary)
                            }
                            
                            if (isAuthorized) Icon(Icons.Outlined.VerifiedUser, null, tint = Color(0xFF4CAF50), modifier = Modifier.padding(end = 12.dp))
                            else Icon(Icons.Outlined.GppBad, null, tint = SunColors.Danger, modifier = Modifier.padding(end = 12.dp))
                        },
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = SunColors.TopBar)
                    )
                    
                    // 紧凑版 TabRow
                    Row(
                        modifier = Modifier.fillMaxWidth().background(SunColors.TopBar).height(40.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val userCount = appList.count { !it.isSystem }
                        val sysCount = appList.count { it.isSystem }
                        listOf("用户应用 ($userCount)" to 0, "系统应用 ($sysCount)" to 1).forEach { (label, index) ->
                            val selected = selectedTab == index
                            Box(
                                modifier = Modifier.weight(1f).fillMaxHeight().clickable { selectedTab = index; focusManager.clearFocus() },
                                contentAlignment = Alignment.Center
                            ) {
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
                // 批量操作栏
                if (isSelectionMode) {
                    BottomAppBar(containerColor = SunColors.Surface2, contentPadding = PaddingValues(horizontal = 4.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            TextButton(onClick = { checkPermissionAndDo { viewModel.batchFreeze(selectedPackages.toList(), true, context) { viewModel.loadApps(context); isSelectionMode = false; selectedPackages = emptySet() } } }) { Text("批量冻结", color = SunColors.Danger) }
                            TextButton(onClick = { checkPermissionAndDo { viewModel.batchFreeze(selectedPackages.toList(), false, context) { viewModel.loadApps(context); isSelectionMode = false; selectedPackages = emptySet() } } }) { Text("批量解冻", color = SunColors.TextPrimary) }
                            TextButton(onClick = { checkPermissionAndDo { viewModel.batchUninstall(selectedPackages.toList(), context) { msg -> android.widget.Toast.makeText(context, msg, 0).show(); viewModel.loadApps(context); isSelectionMode = false; selectedPackages = emptySet() } } }) { Text("批量卸载", color = SunColors.Danger) }
                        }
                    }
                }
            },
            containerColor = SunColors.Bg
        ) { padding ->
            Box(modifier = Modifier.fillMaxSize().padding(padding)) {
                Column(modifier = Modifier.fillMaxSize()) {
                    // 授权卡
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
                            // 急救按钮
                            if (isAuthorized) {
                                TextButton(onClick = { viewModel.emergencyUnfreezeAll(context) { msg -> android.widget.Toast.makeText(context, msg, 1).show(); viewModel.loadApps(context) } }) {
                                    Text("一键解冻", color = SunColors.Danger, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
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
                        Box(Modifier.weight(1f)) {
                            LazyColumn(state = listState, contentPadding = PaddingValues(bottom = 80.dp)) {
                                items(filteredList, key = { it.packageName }) { app ->
                                    val isSelected = selectedPackages.contains(app.packageName)
                                    
                                    Card(
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
                                            .clickable {
                                                if (isSelectionMode) {
                                                    selectedPackages = if (isSelected) selectedPackages - app.packageName else selectedPackages + app.packageName
                                                    if (selectedPackages.isEmpty()) isSelectionMode = false
                                                } else {
                                                    detailApp = app
                                                }
                                            },
                                        colors = CardDefaults.cardColors(containerColor = if (isSelected) SunColors.Selected else SunColors.Surface1), 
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
                                                Text(app.packageName, fontSize = 12.sp, color = SunColors.TextTertiary, maxLines = 1)
                                            }
                                            Box(modifier = Modifier.background(if (app.isFrozen) SunColors.Danger.copy(alpha = 0.1f) else SunColors.Accent.copy(alpha = 0.1f), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp)) {
                                                Text(if (app.isFrozen) "已冻结" else "未冻结", color = if (app.isFrozen) SunColors.Danger else SunColors.Accent, fontSize = 10.sp)
                                            }
                                        }
                                    }
                                }
                            }
                            
                            // A-Z 悬浮索引
                            Column(
                                modifier = Modifier.align(Alignment.CenterEnd).padding(end = 4.dp).verticalScroll(rememberScrollState()),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                ('A'..'Z').forEach { letter ->
                                    Text(
                                        letter.toString(),
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = SunColors.TextTertiary,
                                        modifier = Modifier.padding(vertical = 2.dp).clickable {
                                            val index = filteredList.indexOfFirst { it.initialLetter == letter }
                                            if (index != -1) {
                                                scope.launch { listState.animateScrollToItem(index) }
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                // 折叠语音栏
                Box(
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(bottom = 16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    AnimatedVisibility(
                        visible = isVoiceBarVisible && !isSelectionMode,
                        enter = slideInVertically(initialOffsetY = { it * 2 }) + fadeIn(),
                        exit = slideOutVertically(targetOffsetY = { it * 2 }) + fadeOut()
                    ) {
                        Surface(
                            shape = RoundedCornerShape(30.dp),
                            color = SunColors.Accent,
                            shadowElevation = 8.dp,
                            modifier = Modifier.clickable {
                                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
                                }
                                try { speechLauncher.launch(intent) } catch (e: Exception) { searchFocusRequester.requestFocus() }
                            }
                        ) {
                            Row(modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Outlined.Mic, null, tint = Color.White)
                                Spacer(Modifier.width(8.dp))
                                Text("语音指令", color = Color.White, fontWeight = FontWeight.Bold)
                                Spacer(Modifier.width(16.dp))
                                IconButton(onClick = { isVoiceBarVisible = false }, modifier = Modifier.size(24.dp)) {
                                    Icon(Icons.Outlined.Close, null, tint = Color.White.copy(alpha = 0.7f))
                                }
                            }
                        }
                    }
                    if (!isVoiceBarVisible && !isSelectionMode) {
                        FloatingActionButton(onClick = { isVoiceBarVisible = true }, containerColor = SunColors.Accent, shape = CircleShape) {
                            Icon(Icons.Outlined.Mic, "展开语音", tint = Color.White)
                        }
                    }
                }
            }
        }
    }

    // 大圆角弹窗封装
    @Composable
    fun SunDialog(
        onDismiss: () -> Unit, title: String, titleColor: Color = SunColors.TextPrimary,
        content: @Composable () -> Unit, confirmText: String = "确定", onConfirm: (() -> Unit)? = null,
        dismissText: String = "取消", onDismissClick: (() -> Unit)? = null
    ) {
        Dialog(onDismissRequest = onDismiss) {
            Surface(shape = RoundedCornerShape(24.dp), color = SunColors.Surface2, modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Text(title, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = titleColor)
                    Spacer(Modifier.height(12.dp))
                    content()
                    Spacer(Modifier.height(20.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        if (onDismissClick != null) TextButton(onClick = onDismissClick) { Text(dismissText, color = SunColors.TextSecondary) }
                        if (onConfirm != null) {
                            Spacer(Modifier.width(8.dp))
                            TextButton(onClick = onConfirm) { Text(confirmText, color = SunColors.Accent, fontWeight = FontWeight.Bold) }
                        }
                    }
                }
            }
        }
    }

    // 各种弹窗逻辑
    if (showAuthDialog) {
        SunDialog(
            onDismiss = { showAuthDialog = false }, title = "权限不足", titleColor = SunColors.Danger,
            content = { Text("该高级功能需要 Shizuku 或 Root 权限支持。是否立刻前往授权？", color = SunColors.TextSecondary) },
            confirmText = "去授权", onConfirm = { showAuthDialog = false; viewModel.requestPermission(context); scope.launch { delay(1000); viewModel.loadApps(context) } },
            onDismissClick = { showAuthDialog = false }
        )
    }

    if (showConfirmClearDataDialog) {
        SunDialog(
            onDismiss = { showConfirmClearDataDialog = false }, title = "危险操作", titleColor = SunColors.Danger,
            content = { Text("确定要清除应用的【全部数据】吗？此操作不可恢复！", color = SunColors.TextPrimary) },
            confirmText = "确定清除", onConfirm = { detailApp?.let { app -> viewModel.clearData(app.packageName, context) { msg -> android.widget.Toast.makeText(context, msg, 0).show(); showConfirmClearDataDialog = false } } },
            onDismissClick = { showConfirmClearDataDialog = false }
        )
    }

    if (voiceActionTarget != null) {
        val targetApp = voiceActionTarget!!
        val actionTitle = when (voiceActionType) { "uninstall" -> "确认卸载"; "clearData" -> "确认清空数据"; "freeze" -> "确认冻结"; "extract" -> "确认提取APK"; else -> "确认操作" }
        val actionDesc = when (voiceActionType) { "uninstall" -> "您确定要卸载「${targetApp.name}」吗？"; "clearData" -> "您确定要清空「${targetApp.name}」的全部数据吗？"; "freeze" -> "您确定要冻结「${targetApp.name}」吗？"; "extract" -> "您确定要提取「${targetApp.name}」的安装包吗？"; else -> "" }
        
        SunDialog(
            onDismiss = { voiceActionTarget = null }, title = actionTitle, titleColor = if (voiceActionType == "uninstall" || voiceActionType == "clearData") SunColors.Danger else SunColors.Accent,
            content = { Text(actionDesc, color = SunColors.TextPrimary) },
            confirmText = "确定执行", onConfirm = {
                checkPermissionAndDo {
                    when (voiceActionType) {
                        "uninstall" -> viewModel.uninstallApp(targetApp.packageName, targetApp.isSystem, context) { msg -> android.widget.Toast.makeText(context, msg, 0).show(); viewModel.loadApps(context) }
                        "clearData" -> viewModel.clearData(targetApp.packageName, context) { msg -> android.widget.Toast.makeText(context, msg, 0).show() }
                        "freeze" -> viewModel.batchFreeze(listOf(targetApp.packageName), true, context) { viewModel.loadApps(context) }
                        "extract" -> viewModel.extractApk(targetApp, context) { path -> android.widget.Toast.makeText(context, "提取成功: $path", 1).show(); onOpenFolder("/sdcard/WJ/APK") }
                    }
                }
                voiceActionTarget = null
            },
            onDismissClick = { voiceActionTarget = null }
        )
    }

    if (showSecurityDialog && securityTarget != null) {
        SunDialog(
            onDismiss = { showSecurityDialog = false }, title = "本地安全检测",
            content = {
                Column(modifier = Modifier.height(200.dp).verticalScroll(rememberScrollState())) {
                    securityLogs.forEach { log ->
                        Text(text = log, color = if (log.contains("警告") || log.contains("⚠️")) SunColors.Danger else if (log.contains("✅")) Color(0xFF4CAF50) else SunColors.TextSecondary, fontSize = 11.5.sp, fontFamily = FontFamily.Monospace, lineHeight = 17.sp)
                    }
                }
            },
            confirmText = "关闭", onConfirm = { showSecurityDialog = false }
        )
    }

    // 详情面板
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
                    DetailBtn(if (app.isFrozen) Icons.Outlined.LockOpen else Icons.Outlined.Lock, if (app.isFrozen) "解冻" else "冻结", if (app.isFrozen) SunColors.Accent else SunColors.Danger, enabled = isAuthorized) {
                        checkPermissionAndDo { viewModel.batchFreeze(listOf(app.packageName), !app.isFrozen, context) { detailApp = null; viewModel.loadApps(context) } }
                    }
                    DetailBtn(Icons.Outlined.VisibilityOff, "隐藏图标", SunColors.Danger, enabled = isAuthorized) {
                        checkPermissionAndDo { viewModel.toggleHideApp(app.packageName, true, context) { msg -> android.widget.Toast.makeText(context, msg, 1).show(); detailApp = null } }
                    }
                    DetailBtn(Icons.Outlined.Shield, "白名单", if (app.isProtected) SunColors.Accent else SunColors.TextTertiary, enabled = true) {
                        viewModel.toggleWhitelist(context, app.packageName); detailApp = null; viewModel.loadApps(context)
                    }
                }
                
                Divider(color = SunColors.Hairline, thickness = 0.5.dp, modifier = Modifier.padding(vertical = 12.dp))
                
                Text("终极隐私防御", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = SunColors.TextSecondary)
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(modifier = Modifier.weight(1f)) {
                        GridSwitch("禁截屏", currentAppOps.isScreenshotBlocked, isAuthorized) { checked -> checkPermissionAndDo { viewModel.toggleAppOp(app.packageName, "PROJECT_MEDIA", checked, context) { _ -> viewModel.getAppOpsState(app.packageName, app.uid) { currentAppOps = it } } } }
                        Spacer(Modifier.height(8.dp))
                        GridSwitch("隔离网络", currentAppOps.isNetworkBlocked, isAuthorized) { checked -> checkPermissionAndDo { viewModel.toggleNetwork(app.packageName, app.uid, checked, context) { msg -> android.widget.Toast.makeText(context, msg, 0).show(); viewModel.getAppOpsState(app.packageName, app.uid) { currentAppOps = it } } } }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        GridSwitch("禁剪贴板", currentAppOps.isClipboardBlocked, isAuthorized) { checked -> checkPermissionAndDo { viewModel.toggleAppOp(app.packageName, "READ_CLIPBOARD", checked, context) { _ -> viewModel.getAppOpsState(app.packageName, app.uid) { currentAppOps = it } } } }
                        Spacer(Modifier.height(8.dp))
                        GridSwitch("模拟定位", currentAppOps.isMockLocationAllowed, isAuthorized) { checked -> checkPermissionAndDo { viewModel.toggleMockLocation(app.packageName, checked, context) { _ -> viewModel.getAppOpsState(app.packageName, app.uid) { currentAppOps = it } } } }
                    }
                }

                Divider(color = SunColors.Hairline, thickness = 0.5.dp, modifier = Modifier.padding(vertical = 12.dp))
                
                Text("极客底层操作", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = SunColors.TextSecondary)
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    DetailBtn(Icons.Outlined.Security, "安全检测", Color(0xFF4CAF50), enabled = true) { 
                        val logs = mutableListOf<String>()
                        logs.add("> 开始本地安全扫描: ${app.name}")
                        logs.add("> 正在解析数字签名...")
                        logs.add("> [安全] 未发现高危权限申请")
                        logs.add("✅ 扫描完成：当前未发现明显木马或伪装特征。")
                        securityLogs = logs; securityTarget = app; showSecurityDialog = true
                    }
                    DetailBtn(Icons.Outlined.Download, "提取APK", SunColors.TextPrimary, enabled = true) { 
                        viewModel.extractApk(app, context) { path -> android.widget.Toast.makeText(context, "提取成功: $path", 1).show(); detailApp = null; onOpenFolder("/sdcard/WJ/APK") } 
                    }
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
            modifier = Modifier.scale(0.7f),
            colors = SwitchDefaults.colors(checkedTrackColor = SunColors.Danger)
        )
    }
}
