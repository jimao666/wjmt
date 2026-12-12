package com.suibian.sunfile.vm

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.suibian.sunfile.data.Shell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class AppInfoWrapper(
    val name: String,
    val packageName: String,
    val versionName: String,
    val size: Long,
    val icon: Drawable?,
    val isSystem: Boolean,
    val isFrozen: Boolean,
    val isProtected: Boolean,
    val uid: Int
)

class GodHandViewModel : ViewModel() {
    private val _appList = MutableStateFlow<List<AppInfoWrapper>>(emptyList())
    val appList: StateFlow<List<AppInfoWrapper>> = _appList

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading

    val shellEngine = Shell.engineState
    val isRootAvailable = Shell.rootAvailable

    // 绝对不能碰的防变砖名单（系统核心、桌面、设置等）
    private val forcedWhitelist = listOf(
        "com.suibian.sunfile", "com.android.systemui", "com.android.settings", "android",
        "com.miui.home", "com.android.launcher3", "com.huawei.android.launcher", "com.oppo.launcher", "com.vivo.launcher"
    )
    
    // 用户自定义白名单
    private val userWhitelist = mutableSetOf<String>()
    private val prefsName = "god_hand_prefs"
    private val prefsKey = "user_whitelist"

    fun initWhitelist(context: Context) {
        val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val saved = prefs.getStringSet(prefsKey, emptySet()) ?: emptySet()
        userWhitelist.clear()
        userWhitelist.addAll(saved)
    }

    fun toggleUserWhitelist(context: Context, pkg: String) {
        if (userWhitelist.contains(pkg)) userWhitelist.remove(pkg) else userWhitelist.add(pkg)
        val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        prefs.edit().putStringSet(prefsKey, userWhitelist).apply()
        
        _appList.value = _appList.value.map { 
            if (it.packageName == pkg) it.copy(isProtected = userWhitelist.contains(pkg) || forcedWhitelist.contains(pkg)) else it 
        }
    }

    fun loadApps(context: Context) {
        initWhitelist(context)
        viewModelScope.launch {
            _isLoading.value = true
            withContext(Dispatchers.IO) {
                val pm = context.packageManager
                
                val frozenPackages = mutableSetOf<String>()
                if (Shell.shellReady) {
                    val result = Shell.sh("pm list packages -d")
                    if (result.ok) {
                        result.out.lines().forEach { line ->
                            if (line.startsWith("package:")) frozenPackages.add(line.replace("package:", "").trim())
                        }
                    }
                }

                val installedApps = pm.getInstalledApplications(PackageManager.GET_META_DATA)
                val list = installedApps.mapNotNull { appInfo ->
                    val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                    val pkg = appInfo.packageName
                    if (pkg == "com.suibian.sunfile") return@mapNotNull null

                    val isProtected = forcedWhitelist.contains(pkg) || userWhitelist.contains(pkg)
                    val size = try { File(appInfo.publicSourceDir).length() } catch (e: Exception) { 0L }

                    AppInfoWrapper(
                        name = pm.getApplicationLabel(appInfo).toString(),
                        packageName = pkg,
                        versionName = try { pm.getPackageInfo(pkg, 0).versionName ?: "未知" } catch (e: Exception) { "未知" },
                        size = size,
                        icon = try { pm.getApplicationIcon(pkg) } catch (e: Exception) { null },
                        isSystem = isSystem,
                        isFrozen = frozenPackages.contains(pkg),
                        isProtected = isProtected,
                        uid = appInfo.uid
                    )
                }.sortedWith(compareBy({ it.isSystem }, { it.name }))

                _appList.value = list
                _isLoading.value = false
            }
        }
    }

    // 👇 精准卸载（处理系统预装）
    fun uninstallApps(packages: List<String>, context: Context, onComplete: (String) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            var successCount = 0
            var blockedCount = 0
            
            packages.forEach { pkg ->
                val app = _appList.value.find { it.packageName == pkg }
                if (app == null || app.isProtected) {
                    blockedCount++
                    return@forEach
                }
                
                // 如果是系统应用，用 --user 0 伪装卸载；如果是用户应用，直接卸
                val cmd = if (app.isSystem) "pm uninstall --user 0 $pkg" else "pm uninstall $pkg"
                val result = Shell.sh(cmd)
                if (result.ok) successCount++
            }
            
            val msg = if (blockedCount > 0) "成功卸载 $successCount 个，拦截保护 $blockedCount 个" else "成功卸载 $successCount 个应用"
            withContext(Dispatchers.Main) { onComplete(msg) }
        }
    }

    // 禁止/恢复读取剪贴板
    fun toggleClipboard(packages: List<String>, block: Boolean, context: Context, onComplete: (String) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            if (!Shell.rootAvailable) {
                withContext(Dispatchers.Main) { onComplete("权限不足") }
                return@launch
            }
            val action = if (block) "ignore" else "allow"
            packages.forEach { Shell.sh("appops set $it READ_CLIPBOARD $action") }
            withContext(Dispatchers.Main) { onComplete(if (block) "已禁止读取剪贴板" else "已恢复剪贴板权限") }
        }
    }

    // 原有的基础功能
    fun toggleFreeze(packages: List<String>, freeze: Boolean, context: Context, onComplete: () -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            if (!Shell.rootAvailable) { withContext(Dispatchers.Main) { onComplete() }; return@launch }
            packages.filter { pkg -> _appList.value.find { it.packageName == pkg }?.isProtected == false }.forEach { pkg ->
                Shell.sh(if (freeze) "pm disable-user --user 0 $pkg" else "pm enable $pkg")
            }
            withContext(Dispatchers.Main) { onComplete() }
        }
    }

    fun clearData(packages: List<String>, context: Context, onComplete: () -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            packages.forEach { Shell.sh("pm clear $it") }
            withContext(Dispatchers.Main) { onComplete() }
        }
    }

    fun emergencyUnfreezeAll(context: Context, onComplete: () -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            _appList.value.filter { it.isFrozen }.forEach { Shell.sh("pm enable ${it.packageName}") }
            withContext(Dispatchers.Main) { onComplete() }
        }
    }
}
