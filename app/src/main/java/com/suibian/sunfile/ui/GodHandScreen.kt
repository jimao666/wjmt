package com.suibian.sunfile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.suibian.sunfile.data.Shell
import com.suibian.sunfile.data.ShellEngine
import com.suibian.sunfile.vm.GodHandViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GodHandScreen(
    onBack: () -> Unit,
    viewModel: GodHandViewModel = viewModel()
) {
    val context = LocalContext.current
    val appList by viewModel.appList.collectAsState()
    val isLoading by viewModel.isLoading.collectAsState()
    val engine by Shell.engineState.collectAsState() // 监听底层引擎状态

    var searchText by remember { mutableStateOf("") }
    var selectedPackages by remember { mutableStateOf(setOf<String>()) }
    var isSelectionMode by remember { mutableStateOf(false) }
    var showConfirmClearDataDialog by remember { mutableStateOf(false) }

    // 过滤
    val filteredList = appList.filter {
        it.name.contains(searchText, ignoreCase = true) || it.packageName.contains(searchText, ignoreCase = true)
    }

    LaunchedEffect(Unit) {
        viewModel.loadApps(context)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("上帝之手", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, contentDescription = "返回") }
                },
                actions = {
                    // 紧急恢复按钮
                    TextButton(onClick = { 
                        viewModel.emergencyUnfreezeAll(context) { viewModel.loadApps(context) } 
                    }) {
                        Text("一键解冻", color = Color.Red, fontWeight = FontWeight.Bold)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            )
        },
        bottomBar = {
            if (isSelectionMode) {
                BottomAppBar(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    contentPadding = PaddingValues(horizontal = 4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = { 
                            viewModel.toggleFreeze(selectedPackages.toList(), true, context) {
                                isSelectionMode = false; selectedPackages = emptySet(); viewModel.loadApps(context)
                            }
                        }) { Text("冻结", color = Color.Red) }

                        TextButton(onClick = { 
                            viewModel.toggleFreeze(selectedPackages.toList(), false, context) {
                                isSelectionMode = false; selectedPackages = emptySet(); viewModel.loadApps(context)
                            }
                        }) { Text("解冻") }

                        TextButton(onClick = { 
                            showConfirmClearDataDialog = true 
                        }) { Text("清数据", color = Color.Red) }

                        TextButton(onClick = { 
                            viewModel.clearCacheOnly(selectedPackages.toList()) {
                                isSelectionMode = false; selectedPackages = emptySet()
                            }
                        }) { Text("清缓存") }

                        TextButton(onClick = { 
                            viewModel.forceStop(selectedPackages.toList()) {
                                isSelectionMode = false; selectedPackages = emptySet()
                            }
                        }) { Text("强停") }
                    }
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 12.dp)
        ) {
            // 状态卡
            Card(
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (engine != ShellEngine.NONE && engine != ShellEngine.NATIVE) Color(0xFFE8F5E9) else Color(0xFFFFEBEE)
                )
            ) {
                Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "当前通道: ${Shell.engineLabel}",
                        fontWeight = FontWeight.Bold,
                        color = if (engine != ShellEngine.NONE && engine != ShellEngine.NATIVE) Color(0xFF2E7D32) else Color(0xFFC62828)
                    )
                    Spacer(Modifier.weight(1f))
                    Text(text = "共 ${appList.size} 个应用", fontSize = 12.sp, color = Color.Gray)
                }
            }

            // 搜索框
            OutlinedTextField(
                value = searchText,
                onValueChange = { searchText = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("搜索应用名称或包名") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true
            )

            if (isLoading) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            } else {
                LazyColumn(modifier = Modifier.weight(1f)) {
                    items(filteredList, key = { it.packageName }) { app ->
                        val isSelected = selectedPackages.contains(app.packageName)

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (isSelectionMode) {
                                        selectedPackages = if (isSelected) selectedPackages - app.packageName else selectedPackages + app.packageName
                                        if (selectedPackages.isEmpty()) isSelectionMode = false
                                    } else {
                                        // 非多选状态下，长按进入多选，单击可查看信息
                                    }
                                }
                                .padding(vertical = 12.dp, horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (isSelectionMode) {
                                Checkbox(
                                    checked = isSelected,
                                    onCheckedChange = { checked ->
                                        selectedPackages = if (checked) selectedPackages + app.packageName else selectedPackages - app.packageName
                                        if (selectedPackages.isEmpty()) isSelectionMode = false
                                    }
                                )
                                Spacer(Modifier.width(8.dp))
                            }

                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(text = app.name, fontWeight = FontWeight.Medium, fontSize = 16.sp)
                                    if (app.isFrozen) {
                                        Spacer(Modifier.width(8.dp))
                                        Text("已冻结", color = Color.Red, fontSize = 12.sp)
                                    }
                                    if (app.isProtected) {
                                        Spacer(Modifier.width(8.dp))
                                        Icon(Icons.Default.Shield, contentDescription = "受保护", tint = Color.Blue, modifier = Modifier.size(14.dp))
                                    }
                                }
                                Text(text = app.packageName, color = Color.Gray, fontSize = 12.sp)
                            }

                            // 长按进入多选
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .padding(8.dp)
                                    .clickable(
                                        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                                        indication = null
                                    ) {
                                        // 此处简化为长按逻辑
                                        isSelectionMode = true
                                        selectedPackages = selectedPackages + app.packageName
                                    }
                            )
                        }
                        Divider()
                    }
                }
            }
        }
    }

    // 清数据确认弹窗
    if (showConfirmClearDataDialog) {
        AlertDialog(
            onDismissRequest = { showConfirmClearDataDialog = false },
            title = { Text("危险操作") },
            text = { Text("确定要清除选中应用的【全部数据】吗？此操作相当于恢复出厂设置，账号数据将全部丢失，不可恢复！") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.clearData(selectedPackages.toList(), context) {
                        isSelectionMode = false; selectedPackages = emptySet(); showConfirmClearDataDialog = false
                    }
                }) { Text("确定清除", color = Color.Red) }
            },
            dismissButton = {
                TextButton(onClick = { showConfirmClearDataDialog = false }) { Text("取消") }
            }
        )
    }
}