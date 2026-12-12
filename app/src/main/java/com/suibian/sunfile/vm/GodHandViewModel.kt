package com.suibian.sunfile.vm

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.suibian.sunfile.data.Shell
import com.suibian.sunfile.data.ShellEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class AppInfoWrapper(
    val name: String,
    val packageName: String,
    val isSystem: Boolean,
    val isFrozen: Boolean,
    val isProtected: Boolean
)

class GodHandViewModel : ViewModel() {
    private val _appList = MutableStateFlow<List<AppInfoWrapper>>(emptyList())
    val appList: StateFlow<List<AppInfoWrapper>> = _appList

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading

    // 获取当前 Shell 状态
    val shellEngine = Shell.engineState
    val isRootAvailable = Shell.rootAvailable

    // 👇 强制白名单，绝不能冻（防变砖）
    private val forcedWhitelist = listOf(
        "com.suibian.sunfile", // 咱们自己
        "com.android.systemui", 
        "com.android.settings",
        "android",
        "com.miui.home", // 小米桌面
        "com.android.launcher3" // 安卓原生桌面
    )
    
    // 👇 用户自定义白名单（实际开发可以存在 SharedPreferences 里）
    private val userWhitelist = mutableSetOf<String>()

    fun loadApps(context: Context) {
        viewModelScope.launch {
            _isLoading.value = true
            withContext(Dispatchers.IO) {
                val pm = context.packageManager
                
                // 1. 用咱们的 Shell 拿已冻结的包名
                val frozenPackages = mutableSetOf<String>()
                if (Shell.shellReady) {
                    val result = Shell.sh("pm list packages -d")
                    if (result.ok) {
                        result.out.lines().forEach { line ->
                            if (line.startsWith("package:")) {
                                frozenPackages.add(line.replace("package:", "").trim())
                            }
                        }
                    }
                }

                // 2. 拿所有已安装的应用
                val installedApps = pm.getInstalledApplications(PackageManager.GET_META_DATA)
                val list = installedApps.mapNotNull { appInfo ->
                    val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                    val pkg = appInfo.packageName
                    
                    // 咱们只显示第三方应用，如果要显示系统应用可以去掉这一行
                    if (isSystem && !forcedWhitelist.contains(pkg)) return@mapNotNull null

                    val isProtected = forcedWhitelist.contains(pkg) || userWhitelist.contains(pkg)
                    
                    AppInfoWrapper(
                        name = pm.getApplicationLabel(appInfo).toString(),
                        packageName = pkg,
                        isSystem = isSystem,
                        isFrozen = frozenPackages.contains(pkg),
                        isProtected = isProtected
                    )
                }.sortedBy { it.name }

                _appList.value = list
                _isLoading.value = false
            }
        }
    }

    // 👇 批量冻结 / 解冻
    fun toggleFreeze(packages: List<String>, freeze: Boolean, context: Context, onComplete: () -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val validPackages = packages.filter { pkg ->
                val app = _appList.value.find { it.packageName == pkg }
                app != null && !app.isProtected // 安全拦截：白名单绝对不冻
            }
            
            validPackages.forEach { pkg ->
                val cmd = if (freeze) "pm disable-user --user 0 $pkg" else "pm enable $pkg"
                Shell.sh(cmd)
            }
            // 操作完刷新列表
            withContext(Dispatchers.Main) { onComplete() }
        }
    }

    // 👇 清除数据 (恢复出厂，危险)
    fun clearData(packages: List<String>, context: Context, onComplete: () -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            packages.forEach { pkg -> Shell.sh("pm clear $pkg") }
            withContext(Dispatchers.Main) { onComplete() }
        }
    }

    // 👇 仅清理缓存 (保留数据)
    fun clearCacheOnly(packages: List<String>, onComplete: () -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            packages.forEach { pkg -> 
                // 需要 Shizuku/Root 才有权限删除 data 目录
                if (Shell.rootAvailable) {
                    Shell.sh("rm -rf /data/data/$pkg/cache/*")
                    Shell.sh("rm -rf /data/data/$pkg/code_cache/*")
                }
            }
            withContext(Dispatchers.Main) { onComplete() }
        }
    }

    // 👇 强制停止
    fun forceStop(packages: List<String>, onComplete: () -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            packages.forEach { pkg -> Shell.sh("am force-stop $pkg") }
            withContext(Dispatchers.Main) { onComplete() }
        }
    }

    // 👇 一键紧急恢复：解冻所有（怕把系统搞卡死用）
    fun emergencyUnfreezeAll(context: Context, onComplete: () -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val frozen = _appList.value.filter { it.isFrozen }.map { it.packageName }
            frozen.forEach { pkg -> Shell.sh("pm enable $pkg") }
            withContext(Dispatchers.Main) { onComplete() }
        }
    }
    
    // 切换白名单状态
    fun toggleUserWhitelist(pkg: String) {
        if (userWhitelist.contains(pkg)) userWhitelist.remove(pkg) else userWhitelist.add(pkg)
        // 这里刷新一下列表更新UI
        _appList.value = _appList.value.map { 
            if (it.packageName == pkg) it.copy(isProtected = userWhitelist.contains(pkg) || forcedWhitelist.contains(pkg)) else it 
        }
    }
}