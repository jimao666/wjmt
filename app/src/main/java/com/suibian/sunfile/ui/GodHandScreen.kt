package com.suibian.sunfile.ui

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import java.util.Locale
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun GodHandScreen(
    onBack: () -> Unit,
    viewModel: GodHandViewModel = viewModel()
) {
    val context = LocalContext.current
    val appList by viewModel.appList.collectAsState()
    val isLoading by viewModel.isLoading.collectAsState()
    val engine by viewModel.shellEngine.collectAsState()

    var searchText by remember { mutableStateOf("") }
    var selectedTab by remember { mutableIntStateOf(0) }
    var selectedPackages by remember { mutableStateOf(setOf<String>()) }
    var isSelectionMode by remember { mutableStateOf(false) }
    var showActionSheet by remember { mutableStateOf(false) }

    // 👇 语音助手相关状态
    var showVoiceResultDialog by remember { mutableStateOf(false) }
    var voiceMatchedApps by remember { mutableStateOf<List<AppInfoWrapper>>(emptyList()) }
    var voiceQuery by remember { mutableStateOf("") }

    val filteredList = appList.filter {
        val matchTab = if (selectedTab == 0) !it.isSystem else it.isSystem
        val matchSearch = it.name.contains(searchText, ignoreCase = true) || it.packageName.contains(searchText, ignoreCase = true)
        matchTab && matchSearch
    }

    LaunchedEffect(Unit) { viewModel.loadApps(context) }

    // 👇 核心：语音识别结果处理
    val speechLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spokenText = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: ""
            if (spokenText.isNotBlank()) {
                // 清洗语音口令，去掉“打开”、“帮我打开”等前缀
                var keyword = spokenText
                val prefixes = listOf("打开", "请打开", "帮我打开", "启动", "请启动")
                for (p in prefixes) {
                    if (keyword.startsWith(p)) {
                        keyword = keyword.removePrefix(p).trim()
                        break
                    }
                }
                
                voiceQuery = keyword
                // 在全部应用里模糊搜索
                val matched = appList.filter { 
                    it.name.contains(keyword, ignoreCase = true) || 
                    it.packageName.contains(keyword, ignoreCase = true) 
                }
                
                if (matched.isEmpty()) {
                    android.widget.Toast.makeText(context, "没找到包含「$keyword」的应用", android.widget.Toast.LENGTH_SHORT).show()
                } else if (matched.size == 1) {
                    // 只匹配到一个，直接打开
                    launchApp(context, matched.first().packageName)
                } else {
                    // 匹配到多个（比如“抖音”和“抖音极速版”），弹窗让用户选
                    voiceMatchedApps = matched
                    showVoiceResultDialog = true
                }
            }
        }
    }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Text("上帝之手", fontWeight = FontWeight.Bold, color = SunColors.TextPrimary) },
                    navigationIcon = {
                        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回", tint = SunColors.TextPrimary) }
                    },
                    actions = {
                        // 👇 语音助手按钮
                        IconButton(onClick = {
                            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
                                putExtra(RecognizerIntent.EXTRA_PROMPT, "请说：打开应用名...")
                            }
                            try {
                                speechLauncher.launch(intent)
                            } catch (e: Exception) {
                                android.widget.Toast.makeText(context, "您的设备不支持语音识别", android.widget.Toast.LENGTH_SHORT).show()
                            }
                        }) {
                            Icon(Icons.Outlined.Mic, "语音助手", tint = SunColors.Accent)
                        }
                        
                        if (isSelectionMode) {
                            TextButton(onClick = { selectedPackages = emptySet(); isSelectionMode = false }) { 
                                Text("取消", color = SunColors.TextSecondary) 
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = SunColors.TopBar)
                )
                TabRow(
                    selectedTabIndex = selectedTab,
                    containerColor = SunColors.TopBar,
                    contentColor = SunColors.Accent,
                    indicator = { tabPositions ->
                        TabRowDefaults.SecondaryIndicator(modifier = Modifier.tabIndicatorOffset(tabPositions[selectedTab]), color = SunColors.Accent)
                    }
                ) {
                    Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text("用户应用", color = if (selectedTab == 0) SunColors.Accent else SunColors.TextSecondary) })
                    Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text("系统应用", color = if (selectedTab == 1) SunColors.Accent else SunColors.TextSecondary) })
                }
            }
        },
        containerColor = SunColors.Bg
    ) { padding ->
        // ... (中间的通道卡、搜索框、列表代码保持不变) ...
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            // 状态卡（带提权）
            Card(
                modifier = Modifier.fillMaxWidth().padding(12.dp).clickable {
                    if (engine == ShellEngine.NATIVE) { Shell.requestAuto(); viewModel.loadApps(context) }
                },
                colors = CardDefaults.cardColors(containerColor = if (engine == ShellEngine.NATIVE) SunColors.Surface3 else SunColors.AccentSoft),
                shape = SunShapes.Medium
            ) {
                Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("通道: ${Shell.engineLabel}", fontWeight = FontWeight.Bold, color = if (engine == ShellEngine.NATIVE) SunColors.Danger else SunColors.Accent)
                        if (engine == ShellEngine.NATIVE) Text("点击授权 Shizuku/Root 解锁全部功能", fontSize = 11.sp, color = SunColors.TextSecondary)
                    }
                    TextButton(onClick = { viewModel.emergencyUnfreezeAll(context) { viewModel.loadApps(context) } }) {
                        Text("一键解冻", color = SunColors.Danger)
                    }
                }
            }

            // 搜索框
            OutlinedTextField(
                value = searchText, onValueChange = { searchText = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                placeholder = { Text("搜索名称或包名", color = SunColors.TextTertiary) },
                leadingIcon = { Icon(Icons.Outlined.Search, null, tint = SunColors.TextSecondary) },
                singleLine = true, shape = SunShapes.Medium,
                colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = SunColors.Surface1, unfocusedContainerColor = SunColors.Surface1)
            )

            Spacer(Modifier.height(8.dp))

            if (isLoading) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = SunColors.Accent) }
            } else {
                LazyColumn(modifier = Modifier.weight(1f), contentPadding = PaddingValues(bottom = 80.dp)) {
                    items(filteredList, key = { it.packageName }) { app ->
                        val isSelected = selectedPackages.contains(app.packageName)
                        Card(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
                                .combinedClickable(
                                    onClick = {
                                        if (isSelectionMode) {
                                            selectedPackages = if (isSelected) selectedPackages - app.packageName else selectedPackages + app.packageName
                                            if (selectedPackages.isEmpty()) isSelectionMode = false
                                        }
                                    },
                                    onLongClick = {
                                        if (!isSelectionMode) {
                                            isSelectionMode = true
                                            selectedPackages = selectedPackages + app.packageName
                                        }
                                    }
                                ),
                            colors = CardDefaults.cardColors(containerColor = if (isSelected) SunColors.Selected else SunColors.Surface1),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Row(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (app.icon != null) {
                                    Image(app.icon.toBitmap(96, 96).asImageBitmap(), null, modifier = Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)))
                                } else {
                                    Box(Modifier.size(48.dp).background(SunColors.Surface3, RoundedCornerShape(10.dp)))
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(app.name, fontWeight = FontWeight.Medium, fontSize = 16.sp, color = SunColors.TextPrimary)
                                        if (app.isFrozen) { Spacer(Modifier.width(6.dp)); Text("已冻结", color = SunColors.Danger, fontSize = 11.sp) }
                                    }
                                    Text("${app.versionName}  ${Fmt.sizeCompact(app.size)}", fontSize = 12.sp, color = SunColors.TextSecondary)
                                    Text(app.packageName, fontSize = 12.sp, color = SunColors.TextTertiary, maxLines = 1)
                                }
                                IconButton(onClick = { viewModel.toggleUserWhitelist(context, app.packageName) }) {
                                    Icon(
                                        if (app.isProtected) Icons.Outlined.Shield else Icons.Outlined.Shield, 
                                        contentDescription = "保护",
                                        tint = if (app.isProtected) SunColors.Accent else SunColors.TextTertiary.copy(alpha = 0.3f)
                                    )
                                }
                                if (isSelectionMode) {
                                    Checkbox(checked = isSelected, onCheckedChange = { 
                                        selectedPackages = if (it) selectedPackages + app.packageName else selectedPackages - app.packageName
                                        if (selectedPackages.isEmpty()) isSelectionMode = false
                                    })
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // 👇 语音匹配多结果选择弹窗
    if (showVoiceResultDialog) {
        AlertDialog(
            onDismissRequest = { showVoiceResultDialog = false },
            containerColor = SunColors.Surface4,
            title = { Text("找到多个应用", color = SunColors.TextPrimary, fontSize = 16.sp) },
            text = {
                Column {
                    Text("关于「$voiceQuery」的结果：", color = SunColors.TextSecondary, fontSize = 13.sp)
                    Spacer(Modifier.height(8.dp))
                    voiceMatchedApps.forEach { app ->
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable {
                                launchApp(context, app.packageName)
                                showVoiceResultDialog = false
                            }.padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (app.icon != null) {
                                Image(app.icon.toBitmap(64, 64).asImageBitmap(), null, modifier = Modifier.size(32.dp).clip(RoundedCornerShape(6.dp)))
                                Spacer(Modifier.width(10.dp))
                            }
                            Text(app.name, color = SunColors.Accent, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showVoiceResultDialog = false }) { Text("取消", color = SunColors.TextSecondary) }
            }
        )
    }

    // ... (底部高级菜单和悬浮按钮代码保持不变) ...
    if (showActionSheet) {
        ModalBottomSheet(onDismissRequest = { showActionSheet = false }, containerColor = SunColors.Surface2) {
            Column(modifier = Modifier.padding(16.dp).fillMaxWidth()) {
                Text("操作 ${selectedPackages.size} 个应用", fontWeight = FontWeight.Bold, color = SunColors.TextPrimary, fontSize = 18.sp)
                Spacer(Modifier.height(16.dp))
                
                ActionItem(Icons.Outlined.Lock, "冻结应用", "彻底停止后台运行") {
                    viewModel.toggleFreeze(selectedPackages.toList(), true, context) {
                        showActionSheet = false; isSelectionMode = false; selectedPackages = emptySet(); viewModel.loadApps(context)
                    }
                }
                ActionItem(Icons.Outlined.LockOpen, "解冻应用", "恢复应用运行") {
                    viewModel.toggleFreeze(selectedPackages.toList(), false, context) {
                        showActionSheet = false; isSelectionMode = false; selectedPackages = emptySet(); viewModel.loadApps(context)
                    }
                }
                ActionItem(Icons.Outlined.Delete, "卸载应用", "卸载选中的应用 (系统应用等同隐藏)", color = SunColors.Danger) {
                    viewModel.uninstallApps(selectedPackages.toList(), context) { msg ->
                        android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_LONG).show()
                        showActionSheet = false; isSelectionMode = false; selectedPackages = emptySet(); viewModel.loadApps(context)
                    }
                }
                ActionItem(Icons.Outlined.ContentPaste, "禁止读取剪贴板", "防止偷偷复制口令", color = SunColors.Accent) {
                    viewModel.toggleClipboard(selectedPackages.toList(), true, context) { msg ->
                        android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
                        showActionSheet = false
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    if (isSelectionMode && !showActionSheet) {
        Box(modifier = Modifier.fillMaxSize().padding(bottom = 32.dp), contentAlignment = Alignment.BottomCenter) {
            Button(onClick = { showActionSheet = true }, colors = ButtonDefaults.buttonColors(containerColor = SunColors.Accent)) {
                Text("打开上帝之手操作面板")
            }
        }
    }
}

// 👇 辅助函数：启动应用
fun launchApp(context: android.content.Context, packageName: String) {
    try {
        val intent = context.packageManager.getLaunchIntentForPackage(packageName)
        if (intent != null) {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } else {
            android.widget.Toast.makeText(context, "无法启动该应用", android.widget.Toast.LENGTH_SHORT).show()
        }
    } catch (e: Exception) {
        android.widget.Toast.makeText(context, "打开失败: ${e.message}", android.widget.Toast.LENGTH_SHORT).show()
    }
}

@Composable
fun ActionItem(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, subtitle: String, color: Color = SunColors.TextPrimary, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable { onClick() }.padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = color, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(16.dp))
        Column {
            Text(title, color = color, fontWeight = FontWeight.Medium, fontSize = 15.sp)
            Text(subtitle, color = SunColors.TextSecondary, fontSize = 12.sp)
        }
    }
}
