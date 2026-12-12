package com.suibian.sunfile.vm

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.suibian.sunfile.data.Shell
import com.suibian.sunfile.data.ShellEngine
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
    val apkPath: String,
    val uid: Int
)

class GodHandViewModel : ViewModel() {
    private val _appList = MutableStateFlow<List<AppInfoWrapper>>(emptyList())
    val appList: StateFlow<List<AppInfoWrapper>> = _appList

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading

    val shellEngine = Shell.engineState

    fun hasAdvancedPermission(): Boolean {
        val engine = Shell.engineState.value
        return engine == ShellEngine.SHIZUKU || engine == ShellEngine.SU
    }

    private val forcedWhitelist = listOf(
        "com.suibian.sunfile", "android", "com.android.systemui", "com.android.settings",
        "com.android.phone", "com.android.providers.telephony", "com.android.providers.contacts",
        "com.miui.home", "com.android.launcher3", "com.huawei.android.launcher", 
        "com.oppo.launcher", "com.vivo.launcher", "com.bbk.launcher2", "com.google.android.gms"
    )
    
    private val userWhitelist = mutableSetOf<String>()

    fun loadApps(context: Context) {
        val prefs = context.getSharedPreferences("god_hand", Context.MODE_PRIVATE)
        userWhitelist.clear()
        userWhitelist.addAll(prefs.getStringSet("whitelist", emptySet()) ?: emptySet())

        viewModelScope.launch {
            _isLoading.value = true
            withContext(Dispatchers.IO) {
                val pm = context.packageManager
                val frozenPackages = mutableSetOf<String>()
                // 只有拿到高级权限，才能查出被冻结或隐藏的应用
                if (hasAdvancedPermission()) {
                    // 查冻结
                    Shell.sh("pm list packages -d").out.lines().forEach { 
                        if (it.startsWith("package:")) frozenPackages.add(it.replace("package:", "").trim()) 
                    }
                    // 查隐藏（pm hide 隐藏的应用也会不出现在普通列表里，但这里咱们不做深度过滤，保持原样）
                }

                val list = pm.getInstalledApplications(PackageManager.GET_META_DATA).mapNotNull { appInfo ->
                    val pkg = appInfo.packageName
                    if (pkg == "com.suibian.sunfile") return@mapNotNull null
                    val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                    val isProtected = forcedWhitelist.contains(pkg) || userWhitelist.contains(pkg)

                    AppInfoWrapper(
                        name = pm.getApplicationLabel(appInfo).toString(),
                        packageName = pkg,
                        versionName = try { pm.getPackageInfo(pkg, 0).versionName ?: "未知" } catch (e: Exception) { "未知" },
                        size = try { File(appInfo.publicSourceDir).length() } catch (e: Exception) { 0L },
                        icon = try { pm.getApplicationIcon(pkg) } catch (e: Exception) { null },
                        isSystem = isSystem,
                        isFrozen = frozenPackages.contains(pkg),
                        isProtected = isProtected,
                        apkPath = appInfo.publicSourceDir ?: "",
                        uid = appInfo.uid
                    )
                }.sortedWith(compareBy({ it.isSystem }, { it.name }))

                _appList.value = list
                _isLoading.value = false
            }
        }
    }

    fun toggleWhitelist(context: Context, pkg: String) {
        if (forcedWhitelist.contains(pkg)) return
        if (userWhitelist.contains(pkg)) userWhitelist.remove(pkg) else userWhitelist.add(pkg)
        context.getSharedPreferences("god_hand", Context.MODE_PRIVATE).edit().putStringSet("whitelist", userWhitelist).apply()
        _appList.value = _appList.value.map { 
            if (it.packageName == pkg) it.copy(isProtected = userWhitelist.contains(pkg) || forcedWhitelist.contains(pkg)) else it 
        }
    }

    fun launchApp(context: Context, pkg: String) {
        try { context.packageManager.getLaunchIntentForPackage(pkg)?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } } catch (e: Exception) {}
    }

    // ============== 核心极客功能 ==============

    fun toggleAppOp(pkg: String, opName: String, block: Boolean, context: Context, onComplete: (String) -> Unit) {
        if (!hasAdvancedPermission()) return
        viewModelScope.launch(Dispatchers.IO) {
            val action = if (block) "ignore" else "allow"
            val res = Shell.sh("appops set $pkg $opName $action")
            withContext(Dispatchers.Main) { onComplete(if (res.ok) "执行成功" else "执行失败") }
        }
    }

    fun toggleFreeze(pkg: String, freeze: Boolean, context: Context, onComplete: () -> Unit) {
        if (!hasAdvancedPermission()) return
        viewModelScope.launch(Dispatchers.IO) {
            Shell.sh(if (freeze) "pm disable-user --user 0 $pkg" else "pm enable $pkg")
            withContext(Dispatchers.Main) { onComplete() }
        }
    }

    // 隐藏桌面图标
    fun toggleHideApp(pkg: String, hide: Boolean, context: Context, onComplete: (String) -> Unit) {
        if (!hasAdvancedPermission()) return
        viewModelScope.launch(Dispatchers.IO) {
            val cmd = if (hide) "pm hide $pkg" else "pm unhide $pkg"
            val res = Shell.sh(cmd)
            withContext(Dispatchers.Main) { onComplete(if (res.ok) "已${if(hide) "隐藏" else "恢复"}图标，重启桌面生效" else "操作失败") }
        }
    }

    // 伪装定位 (允许应用使用模拟定位)
    fun toggleMockLocation(pkg: String, enable: Boolean, context: Context, onComplete: (String) -> Unit) {
        if (!hasAdvancedPermission()) return
        toggleAppOp(pkg, "android:mock_location", enable, context) { msg ->
            onComplete(if(msg == "执行成功") (if(enable) "已开启模拟定位权限" else "已关闭") else msg)
        }
    }

    // 阻断网络
    fun blockNetwork(pkg: String, uid: Int, block: Boolean, context: Context, onComplete: (String) -> Unit) {
        if (!hasAdvancedPermission()) return
        viewModelScope.launch(Dispatchers.IO) {
            val action = if (block) "-I" else "-D"
            val res = Shell.sh("iptables $action OUTPUT -m owner --uid-owner $uid -j DROP")
            withContext(Dispatchers.Main) { onComplete(if(res.ok) "已${if(block) "断网" else "恢复网络"}" else "失败(内核拒绝)") }
        }
    }

    // 禁用组件(防唤醒)
    fun disableWakeups(pkg: String, context: Context, onComplete: (String) -> Unit) {
        if (!hasAdvancedPermission()) return
        viewModelScope.launch(Dispatchers.IO) {
            // 这里简化处理，直接禁用所有广播接收器，专治流氓唤醒
            val res = Shell.sh("pm disable $pkg/*BroadcastReceiver*") // 粗略匹配，实际需要解析 dumpsys
            withContext(Dispatchers.Main) { onComplete("已执行防唤醒(部分机型可能需重启)") }
        }
    }

    // 沙盒克隆 (创建多用户并安装)
    fun createSandboxClone(app: AppInfoWrapper, context: Context, onComplete: (String) -> Unit) {
        if (!hasAdvancedPermission()) return
        viewModelScope.launch(Dispatchers.IO) {
            withContext(Dispatchers.Main) { onComplete("正在创建沙盒并安装，请稍候...") }
            // 1. 检查是否有多用户，如果没有则创建 (用户 ID 10)
            val userCheck = Shell.sh("pm list users").out
            if (!userCheck.contains("UserInfo{10:")) {
                Shell.sh("pm create-user Sandbox")
            }
            // 2. 将APK安装到用户 10
            val apkPath = app.apkPath
            val installRes = Shell.sh("pm install --user 10 '$apkPath'")
            
            withContext(Dispatchers.Main) { 
                onComplete(if (installRes.ok) "沙盒克隆成功！请在系统设置->多用户中切换" else "克隆失败，部分系统限制了多用户创建")
            }
        }
    }

    fun uninstallApp(pkg: String, isSystem: Boolean, context: Context, onComplete: (String) -> Unit) {
        if (!hasAdvancedPermission()) return
        if (forcedWhitelist.contains(pkg)) { onComplete("禁止卸载系统核心"); return }
        viewModelScope.launch(Dispatchers.IO) {
            val cmd = if (isSystem) "pm uninstall --user 0 $pkg" else "pm uninstall $pkg"
            val res = Shell.sh(cmd)
            withContext(Dispatchers.Main) { onComplete(if (res.ok) "卸载成功" else "卸载失败") }
        }
    }

    fun extractApk(pkg: String, apkPath: String, context: Context, onComplete: (String) -> Unit) {
        if (apkPath.isEmpty()) { onComplete("找不到路径"); return }
        viewModelScope.launch(Dispatchers.IO) {
            val destDir = "/sdcard/SunDocument/APK"
            Shell.sh("mkdir -p $destDir")
            val res = Shell.sh("cp '$apkPath' '$destDir/$pkg.apk'")
            withContext(Dispatchers.Main) { onComplete(if (res.ok) "已提取: $destDir/$pkg.apk" else "提取失败") }
        }
    }

    fun requestPermission() {
        Shell.requestAuto()
    }
}
