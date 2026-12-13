package com.suibian.sunfile.vm

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.Uri
import android.provider.Settings
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.suibian.sunfile.data.Shell
import com.suibian.sunfile.data.ShizukuBridge
import com.suibian.sunfile.data.ShellEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.Collator
import java.util.Locale

data class AppInfoWrapper(
    val name: String,
    val packageName: String,
    val versionName: String,
    val size: Long,
    val icon: Drawable?,
    val isSystem: Boolean,
    val isFrozen: Boolean,
    val isProtected: Boolean,
    val isHidden: Boolean,
    val apkPath: String,
    val uid: Int,
    val permissions: List<String> = emptyList(),
    val installerPackage: String? = null,
    val initialLetter: Char = '#'
)

data class AppOpsState(
    val isClipboardBlocked: Boolean = false,
    val isScreenshotBlocked: Boolean = false,
    val isNetworkBlocked: Boolean = false,
    val isMockLocationAllowed: Boolean = false,
    val isNotificationBlocked: Boolean = false
)

data class ComponentInfoWrapper(
    val name: String,
    val type: String,
    val isEnabled: Boolean
)

class GodHandViewModel : ViewModel() {
    private val _appList = MutableStateFlow<List<AppInfoWrapper>>(emptyList())
    val appList: StateFlow<List<AppInfoWrapper>> = _appList

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading

    val shellEngine = Shell.engineState
    private val hiddenPackages = mutableSetOf<String>()

    fun hasAdvancedPermission(): Boolean {
        val engine = Shell.engineState.value
        return engine == ShellEngine.SHIZUKU || engine == ShellEngine.SU
    }

    fun hasRoot(): Boolean = Shell.engineState.value == ShellEngine.SU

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
        hiddenPackages.clear()
        hiddenPackages.addAll(prefs.getStringSet("hidden_list", emptySet()) ?: emptySet())

        viewModelScope.launch {
            _isLoading.value = true
            withContext(Dispatchers.IO) {
                val pm = context.packageManager
                val frozenPackages = mutableSetOf<String>()
                if (hasAdvancedPermission()) {
                    Shell.sh("pm list packages -d").out.lines().forEach { 
                        if (it.startsWith("package:")) frozenPackages.add(it.replace("package:", "").trim()) 
                    }
                }

                val list = pm.getInstalledApplications(PackageManager.GET_META_DATA).mapNotNull { appInfo ->
                    val pkg = appInfo.packageName
                    if (pkg == "com.suibian.sunfile") return@mapNotNull null
                    val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                    val isProtected = forcedWhitelist.contains(pkg) || userWhitelist.contains(pkg)
                    val pkgInfo = try { pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS) } catch (e: Exception) { null }
                    val appName = pm.getApplicationLabel(appInfo).toString()
                    val firstChar = appName.firstOrNull()?.uppercaseChar() ?: '#'
                    
                    AppInfoWrapper(
                        name = appName,
                        packageName = pkg,
                        versionName = pkgInfo?.versionName ?: "未知",
                        size = try { File(appInfo.publicSourceDir).length() } catch (e: Exception) { 0L },
                        icon = try { pm.getApplicationIcon(pkg) } catch (e: Exception) { null },
                        isSystem = isSystem,
                        isFrozen = frozenPackages.contains(pkg),
                        isProtected = isProtected,
                        isHidden = hiddenPackages.contains(pkg),
                        apkPath = appInfo.publicSourceDir ?: "",
                        uid = appInfo.uid,
                        permissions = pkgInfo?.requestedPermissions?.toList() ?: emptyList(),
                        installerPackage = try {
                            if (android.os.Build.VERSION.SDK_INT >= 30) pm.getInstallSourceInfo(pkg).installingPackageName
                            else pm.getInstallerPackageName(pkg)
                        } catch (e: Exception) { null },
                        initialLetter = if (firstChar in 'A'..'Z') firstChar else '#'
                    )
                }.sortedWith(compareBy({ it.isSystem }, { it.initialLetter }, { Collator.getInstance(Locale.CHINA).getCollationKey(it.name) }))

                _appList.value = list
                _isLoading.value = false
            }
        }
    }

    fun getComponents(pkg: String, context: Context, onComplete: (List<ComponentInfoWrapper>) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val pm = context.packageManager
            val components = mutableListOf<ComponentInfoWrapper>()
            try {
                val pkgInfo = pm.getPackageInfo(pkg, PackageManager.GET_ACTIVITIES or PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS)
                pkgInfo.activities?.forEach { 
                    val state = pm.getComponentEnabledSetting(ComponentName(pkg, it.name))
                    components.add(ComponentInfoWrapper(it.name, "Activity", state != PackageManager.COMPONENT_ENABLED_STATE_DISABLED))
                }
                pkgInfo.services?.forEach { 
                    val state = pm.getComponentEnabledSetting(ComponentName(pkg, it.name))
                    components.add(ComponentInfoWrapper(it.name, "Service", state != PackageManager.COMPONENT_ENABLED_STATE_DISABLED))
                }
                pkgInfo.receivers?.forEach { 
                    val state = pm.getComponentEnabledSetting(ComponentName(pkg, it.name))
                    components.add(ComponentInfoWrapper(it.name, "Receiver", state != PackageManager.COMPONENT_ENABLED_STATE_DISABLED))
                }
            } catch (e: Exception) {}
            withContext(Dispatchers.Main) { onComplete(components) }
        }
    }

    fun toggleComponent(pkg: String, compName: String, enable: Boolean, context: Context, onComplete: (String) -> Unit) {
        if (!hasAdvancedPermission()) return
        viewModelScope.launch(Dispatchers.IO) {
            val action = if (enable) "enable" else "disable"
            val res = Shell.sh("pm $action $pkg/$compName")
            withContext(Dispatchers.Main) { onComplete(if(res.ok) "操作成功" else "操作失败") }
        }
    }

    fun batchFreeze(pkgs: List<String>, freeze: Boolean, context: Context, onComplete: () -> Unit) {
        if (!hasAdvancedPermission()) return
        viewModelScope.launch(Dispatchers.IO) {
            pkgs.filter { pkg -> _appList.value.find { it.packageName == pkg }?.isProtected == false }.forEach { pkg ->
                Shell.sh(if (freeze) "pm disable-user --user 0 $pkg" else "pm enable $pkg")
            }
            withContext(Dispatchers.Main) { onComplete() }
        }
    }

    // 👇 修复：批量卸载不再无脑要 Shizuku
    fun batchUninstall(pkgs: List<String>, context: Context, onComplete: (String) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            var systemCount = 0
            var userCount = 0
            pkgs.forEach { pkg ->
                val app = _appList.value.find { it.packageName == pkg }
                if (app != null && !app.isProtected) {
                    if (app.isSystem) systemCount++ else userCount++
                }
            }
            
            // 如果全是普通应用，尝试逐个调起系统卸载（虽然会弹多次，但符合“不要Shizuku”的要求）
            // 如果有系统应用，必须走底层
            withContext(Dispatchers.Main) {
                if (systemCount > 0) {
                    if (!hasAdvancedPermission()) {
                        onComplete("包含系统应用，需 Shizuku 权限才能批量卸载")
                        return@withContext
                    }
                    // 走静默批量
                    viewModelScope.launch(Dispatchers.IO) {
                        var count = 0
                        pkgs.forEach { pkg ->
                            val app = _appList.value.find { it.packageName == pkg }
                            if (app != null && !app.isProtected) {
                                val cmd = if (app.isSystem) "pm uninstall --user 0 $pkg" else "pm uninstall $pkg"
                                if (Shell.sh(cmd).ok) count++
                            }
                        }
                        withContext(Dispatchers.Main) { onComplete("成功卸载 $count 个应用") }
                    }
                } else {
                    // 全普通应用，直接发 Intent 触发系统 UI
                    pkgs.forEach { pkg ->
                        val app = _appList.value.find { it.packageName == pkg }
                        if (app != null && !app.isProtected) {
                            try {
                                val intent = Intent(Intent.ACTION_DELETE).apply {
                                    data = Uri.parse("package:${app.packageName}")
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                                context.startActivity(intent)
                            } catch (e: Exception) {}
                        }
                    }
                    onComplete("已发起系统卸载请求")
                }
            }
        }
    }

    fun toggleWhitelist(context: Context, pkg: String) {
        if (forcedWhitelist.contains(pkg)) return
        if (userWhitelist.contains(pkg)) userWhitelist.remove(pkg) else userWhitelist.add(pkg)
        context.getSharedPreferences("god_hand", Context.MODE_PRIVATE).edit().putStringSet("whitelist", userWhitelist).apply()
        _appList.value = _appList.value.map { if (it.packageName == pkg) it.copy(isProtected = userWhitelist.contains(pkg) || forcedWhitelist.contains(pkg)) else it }
    }

    fun launchApp(context: Context, pkg: String) {
        try { 
            val intent = context.packageManager.getLaunchIntentForPackage(pkg)
            if (intent != null) {
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } else {
                android.widget.Toast.makeText(context, "该应用无启动界面", android.widget.Toast.LENGTH_SHORT).show()
            }
        } catch (e: Exception) {
            android.widget.Toast.makeText(context, "启动失败: ${e.message}", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    fun openAppSettings(context: Context, pkg: String) {
        try {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:$pkg")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            android.widget.Toast.makeText(context, "无法打开系统设置", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    // 👇 修复：单应用卸载。绝对不碰 Shizuku（除非是系统应用）
fun smartUninstall(app: AppInfoWrapper, context: Context, onComplete: (String) -> Unit) {
    // 1. 检查是否被保护
    if (app.isProtected) { 
        onComplete("受保护应用，禁止操作"); 
        return 
    }
    
    // 2. 系统应用走 Shizuku 隐藏卸载
    if (app.isSystem) {
        if (!hasAdvancedPermission()) { 
            onComplete("卸载系统预装需 Shizuku/Root 权限"); 
            return 
        }
        viewModelScope.launch(Dispatchers.IO) {
            val res = Shell.sh("pm uninstall --user 0 ${app.packageName}")
            withContext(Dispatchers.Main) { 
                onComplete(if (res.ok) "系统预装已隐藏卸载" else "卸载失败") 
                loadApps(context)
            }
        }
    } else {
        // 3. 普通用户应用：直接拉起系统卸载页面，绝对不走 Shizuku
        try {
            val intent = Intent(Intent.ACTION_UNINSTALL_PACKAGE).apply {
                data = Uri.parse("package:${app.packageName}")
                putExtra(Intent.EXTRA_RETURN_RESULT, true)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            onComplete("") // 成功拉起，清空 Toast
        } catch (e: Exception) {
            // 如果 ACTION_UNINSTALL_PACKAGE 失败，降级尝试 ACTION_DELETE
            try {
                val intent = Intent(Intent.ACTION_DELETE).apply {
                    data = Uri.parse("package:${app.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                onComplete("") 
            } catch (e2: Exception) {
                onComplete("系统拒绝调起卸载: ${e2.message}")
            }
        }
    }
}

    fun toggleHideApp(pkg: String, hide: Boolean, context: Context, onComplete: (String) -> Unit) {
        if (!hasAdvancedPermission()) return
        viewModelScope.launch(Dispatchers.IO) {
            val res = Shell.sh(if (hide) "pm hide $pkg" else "pm unhide $pkg")
            if (res.ok) {
                if (hide) hiddenPackages.add(pkg) else hiddenPackages.remove(pkg)
                context.getSharedPreferences("god_hand", Context.MODE_PRIVATE).edit().putStringSet("hidden_list", hiddenPackages).apply()
            }
            withContext(Dispatchers.Main) { onComplete(if (res.ok) "操作成功，桌面需重启" else "操作失败"); loadApps(context) }
        }
    }

    fun getAppOpsState(pkg: String, uid: Int, onComplete: (AppOpsState) -> Unit) {
        if (!hasAdvancedPermission()) { onComplete(AppOpsState()); return }
        viewModelScope.launch(Dispatchers.IO) {
            val clip = Shell.sh("appops get $pkg READ_CLIPBOARD").out.contains("ignore")
            val ss = Shell.sh("appops get $pkg PROJECT_MEDIA").out.contains("ignore")
            val loc = Shell.sh("appops get $pkg android:mock_location").out.contains("allow")
            val net = Shell.sh("iptables -C OUTPUT -m owner --uid-owner $uid -j DROP 2>/dev/null").ok
            val notif = Shell.sh("appops get $pkg POST_NOTIFICATION").out.contains("ignore")
            withContext(Dispatchers.Main) { onComplete(AppOpsState(clip, ss, net, loc, notif)) }
        }
    }

    fun toggleAppOp(pkg: String, opName: String, enable: Boolean, context: Context, onComplete: (String) -> Unit) {
        if (!hasAdvancedPermission()) return
        viewModelScope.launch(Dispatchers.IO) {
            val action = if (enable) "ignore" else "allow"
            val res = Shell.sh("appops set $pkg $opName $action")
            withContext(Dispatchers.Main) { onComplete(if (res.ok) "执行成功" else "执行失败") }
        }
    }

    fun toggleMockLocation(pkg: String, enable: Boolean, context: Context, onComplete: (String) -> Unit) {
        if (!hasAdvancedPermission()) return
        viewModelScope.launch(Dispatchers.IO) {
            val res = Shell.sh("appops set $pkg android:mock_location ${if (enable) "allow" else "ignore"}")
            withContext(Dispatchers.Main) { onComplete(if (res.ok) "执行成功" else "执行失败") }
        }
    }

    fun toggleNetwork(pkg: String, uid: Int, block: Boolean, context: Context, onComplete: (String) -> Unit) {
        if (!hasAdvancedPermission()) return
        viewModelScope.launch(Dispatchers.IO) {
            val res = Shell.sh("iptables ${if (block) "-I" else "-D"} OUTPUT -m owner --uid-owner $uid -j DROP 2>/dev/null")
            withContext(Dispatchers.Main) { onComplete(if(res.ok) "已${if(block) "断网" else "恢复"}" else "失败(需内核支持)") }
        }
    }

    fun clearData(pkg: String, context: Context, onComplete: (String) -> Unit) {
        if (!hasAdvancedPermission()) return
        viewModelScope.launch(Dispatchers.IO) {
            val res = Shell.sh("pm clear $pkg")
            withContext(Dispatchers.Main) { onComplete(if (res.ok) "应用数据已清空" else "清理失败") }
        }
    }

    fun clearCache(pkg: String, context: Context, onComplete: (String) -> Unit) {
        if (!hasAdvancedPermission()) return
        viewModelScope.launch(Dispatchers.IO) {
            Shell.sh("rm -rf /data/data/$pkg/cache/*")
            Shell.sh("rm -rf /data/data/$pkg/code_cache/*")
            withContext(Dispatchers.Main) { onComplete("缓存已清理") }
        }
    }

    fun extractApk(app: AppInfoWrapper, context: Context, onComplete: (String) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val destDir = File("/sdcard/WJ/APK")
                if (!destDir.exists()) destDir.mkdirs()
                val destFile = File(destDir, "${app.packageName}.apk")
                var sourceFile = File(app.apkPath)
                if (!sourceFile.exists() || !sourceFile.canRead()) {
                    val pmPathOut = Shell.sh("pm path ${app.packageName}").out
                    val realPath = pmPathOut.replace("package:", "").trim()
                    if (realPath.isNotEmpty()) sourceFile = File(realPath)
                }
                if (!sourceFile.exists()) { withContext(Dispatchers.Main) { onComplete("找不到源文件") }; return@launch }
                FileInputStream(sourceFile).use { input -> FileOutputStream(destFile).use { output -> input.copyTo(output) } }
                withContext(Dispatchers.Main) { onComplete(destFile.absolutePath) }
            } catch (e: Exception) {
                val res = Shell.sh("cp -f '${app.apkPath}' '/sdcard/WJ/APK/${app.packageName}.apk'")
                withContext(Dispatchers.Main) { onComplete(if (res.ok) "/sdcard/WJ/APK/${app.packageName}.apk" else "提取失败: ${e.message}") }
            }
        }
    }

    fun disableWakeups(pkg: String, context: Context, onComplete: (String) -> Unit) {
        if (!hasAdvancedPermission()) return
        viewModelScope.launch(Dispatchers.IO) {
            Shell.sh("pm disable $pkg/*BroadcastReceiver*")
            withContext(Dispatchers.Main) { onComplete("已执行防唤醒") }
        }
    }

    fun createSandboxClone(app: AppInfoWrapper, context: Context, onComplete: (String) -> Unit) {
        if (!hasAdvancedPermission()) return
        viewModelScope.launch(Dispatchers.IO) {
            withContext(Dispatchers.Main) { onComplete("正在创建沙盒...") }
            val userCheck = Shell.sh("pm list users").out
            if (!userCheck.contains("UserInfo{10:")) Shell.sh("pm create-user Sandbox")
            val installRes = Shell.sh("pm install --user 10 '${app.apkPath}'")
            withContext(Dispatchers.Main) { onComplete(if (installRes.ok) "沙盒克隆成功！" else "克隆失败(系统限制)") }
        }
    }

    fun exportPrivateData(pkg: String, context: Context, onComplete: (String) -> Unit) {
        if (!hasAdvancedPermission()) return
        viewModelScope.launch(Dispatchers.IO) {
            val destDir = "/sdcard/WJ/Data"
            Shell.sh("mkdir -p $destDir")
            val res = Shell.sh("tar -czf $destDir/${pkg}.tar.gz /data/data/$pkg 2>/dev/null")
            withContext(Dispatchers.Main) { onComplete(if(res.ok) "已导出到 $destDir" else "导出失败") }
        }
    }

    fun deepCleanCache(context: Context, onComplete: (String) -> Unit) {
        if (!hasRoot()) { onComplete("需 Root 权限"); return }
        viewModelScope.launch(Dispatchers.IO) {
            Shell.sh("rm -rf /data/dalvik-cache/*")
            Shell.sh("sync")
            withContext(Dispatchers.Main) { onComplete("Dalvik 深度缓存已清理") }
        }
    }

    fun applyHostsAdBlock(context: Context, onComplete: (String) -> Unit) {
        if (!hasRoot()) { onComplete("需 Root 权限"); return }
        viewModelScope.launch(Dispatchers.IO) {
            val hosts = "127.0.0.1 ad.doubleclick.net\n127.0.0.1 googleads.g.doubleclick.net"
            val res = Shell.sh("echo '$hosts' >> /system/etc/hosts")
            withContext(Dispatchers.Main) { onComplete(if(res.ok) "Hosts 广告拦截已应用" else "需要挂载系统可写") }
        }
    }

    fun setDpi(dpi: Int, context: Context, onComplete: (String) -> Unit) {
        if (!hasRoot()) { onComplete("需 Root 权限"); return }
        viewModelScope.launch(Dispatchers.IO) {
            val res = Shell.sh("wm density $dpi")
            withContext(Dispatchers.Main) { onComplete(if(res.ok) "DPI 已修改为 $dpi" else "修改失败") }
        }
    }

    fun resetDpi(context: Context, onComplete: (String) -> Unit) {
        if (!hasRoot()) { onComplete("需 Root 权限"); return }
        viewModelScope.launch(Dispatchers.IO) {
            Shell.sh("wm density reset")
            withContext(Dispatchers.Main) { onComplete("DPI 已恢复默认") }
        }
    }

    fun emergencyUnfreezeAll(context: Context, onComplete: (String) -> Unit) {
        if (!hasAdvancedPermission()) return
        viewModelScope.launch(Dispatchers.IO) {
            var count = 0
            _appList.value.filter { it.isFrozen }.forEach { if (Shell.sh("pm enable ${it.packageName}").ok) count++ }
            withContext(Dispatchers.Main) { onComplete("急救完成，已解冻 $count 个应用") }
        }
    }

    fun requestPermission(context: Context) {
        if (ShizukuBridge.installed(context)) {
            if (ShizukuBridge.running()) {
                if (!ShizukuBridge.permitted()) ShizukuBridge.requestPermission()
                else Shell.requestShizuku()
            } else {
                android.widget.Toast.makeText(context, "请先启动 Shizuku 服务", android.widget.Toast.LENGTH_SHORT).show()
                try { context.startActivity(context.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) {}
            }
        } else {
            android.widget.Toast.makeText(context, "未安装 Shizuku", android.widget.Toast.LENGTH_LONG).show()
            try { context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://github.com/RikkaApps/Shizuku/releases")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) {}
        }
    }
}
