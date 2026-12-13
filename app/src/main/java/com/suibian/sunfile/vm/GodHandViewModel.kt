package com.suibian.sunfile.vm

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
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
    val isMockLocationAllowed: Boolean = false
)

class GodHandViewModel : ViewModel() {
    private val _appList = MutableStateFlow<List<AppInfoWrapper>>(emptyList())
    val appList: StateFlow<List<AppInfoWrapper>> = _appList

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading

    // 记录被隐藏的包名，方便找回
    private val hiddenPackages = mutableSetOf<String>()
    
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
                    val isHidden = hiddenPackages.contains(pkg)
                    
                    val pkgInfo = try { pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS) } catch (e: Exception) { null }
                    val perms = pkgInfo?.requestedPermissions?.toList() ?: emptyList()
                    val appName = pm.getApplicationLabel(appInfo).toString()
                    
                    // 提取首字母用于 A-Z 索引
                    val firstChar = appName.firstOrNull()?.uppercaseChar() ?: '#'
                    val initial = if (firstChar in 'A'..'Z') firstChar else '#'

                    AppInfoWrapper(
                        name = appName,
                        packageName = pkg,
                        versionName = pkgInfo?.versionName ?: "未知",
                        size = try { File(appInfo.publicSourceDir).length() } catch (e: Exception) { 0L },
                        icon = try { pm.getApplicationIcon(pkg) } catch (e: Exception) { null },
                        isSystem = isSystem,
                        isFrozen = frozenPackages.contains(pkg),
                        isProtected = isProtected,
                        isHidden = isHidden,
                        apkPath = appInfo.publicSourceDir ?: "",
                        uid = appInfo.uid,
                        permissions = perms,
                        installerPackage = try {
                            if (android.os.Build.VERSION.SDK_INT >= 30) pm.getInstallSourceInfo(pkg).installingPackageName
                            else pm.getInstallerPackageName(pkg)
                        } catch (e: Exception) { null },
                        initialLetter = initial
                    )
                }.sortedWith(compareBy({ it.isSystem }, { it.initialLetter }, { Collator.getInstance(Locale.CHINA).getCollationKey(it.name) }))

                _appList.value = list
                _isLoading.value = false
            }
        }
    }

    // 批量冻结/解冻
    fun batchFreeze(pkgs: List<String>, freeze: Boolean, context: Context, onComplete: () -> Unit) {
        if (!hasAdvancedPermission()) return
        viewModelScope.launch(Dispatchers.IO) {
            pkgs.filter { pkg -> _appList.value.find { it.packageName == pkg }?.isProtected == false }.forEach { pkg ->
                Shell.sh(if (freeze) "pm disable-user --user 0 $pkg" else "pm enable $pkg")
            }
            withContext(Dispatchers.Main) { onComplete() }
        }
    }

    // 批量卸载
    fun batchUninstall(pkgs: List<String>, context: Context, onComplete: (String) -> Unit) {
        if (!hasAdvancedPermission()) return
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

    // 隐藏与恢复
    fun toggleHideApp(pkg: String, hide: Boolean, context: Context, onComplete: (String) -> Unit) {
        if (!hasAdvancedPermission()) return
        viewModelScope.launch(Dispatchers.IO) {
            val cmd = if (hide) "pm hide $pkg" else "pm unhide $pkg"
            val res = Shell.sh(cmd)
            if (res.ok) {
                if (hide) hiddenPackages.add(pkg) else hiddenPackages.remove(pkg)
                context.getSharedPreferences("god_hand", Context.MODE_PRIVATE).edit().putStringSet("hidden_list", hiddenPackages).apply()
            }
            withContext(Dispatchers.Main) { 
                onComplete(if (res.ok) "已${if(hide) "隐藏" else "恢复"}图标，请重启桌面生效" else "操作失败") 
                loadApps(context)
            }
        }
    }

    // 获取隐私状态
    fun getAppOpsState(pkg: String, uid: Int, onComplete: (AppOpsState) -> Unit) {
        if (!hasAdvancedPermission()) { onComplete(AppOpsState()); return }
        viewModelScope.launch(Dispatchers.IO) {
            val clipOut = Shell.sh("appops get $pkg READ_CLIPBOARD").out
            val ssOut = Shell.sh("appops get $pkg PROJECT_MEDIA").out
            val locOut = Shell.sh("appops get $pkg android:mock_location").out
            val netOut = Shell.sh("iptables -C OUTPUT -m owner --uid-owner $uid -j DROP 2>/dev/null")

            withContext(Dispatchers.Main) {
                onComplete(AppOpsState(
                    isClipboardBlocked = clipOut.contains("ignore"),
                    isScreenshotBlocked = ssOut.contains("ignore"),
                    isMockLocationAllowed = locOut.contains("allow"),
                    isNetworkBlocked = netOut.ok
                ))
            }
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
            val action = if (enable) "allow" else "ignore"
            val res = Shell.sh("appops set $pkg android:mock_location $action")
            withContext(Dispatchers.Main) { onComplete(if (res.ok) "执行成功" else "执行失败") }
        }
    }

    fun toggleNetwork(pkg: String, uid: Int, block: Boolean, context: Context, onComplete: (String) -> Unit) {
        if (!hasAdvancedPermission()) return
        viewModelScope.launch(Dispatchers.IO) {
            val action = if (block) "-I" else "-D"
            val res = Shell.sh("iptables $action OUTPUT -m owner --uid-owner $uid -j DROP 2>/dev/null")
            withContext(Dispatchers.Main) { onComplete(if(res.ok) "已${if(block) "断网" else "恢复网络"}" else "失败(内核拒绝)") }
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
                withContext(Dispatchers.Main) { 
                    onComplete(if (res.ok) "/sdcard/WJ/APK/${app.packageName}.apk" else "提取失败: ${e.message}")
                }
            }
        }
    }

    // 一键急救解冻
    fun emergencyUnfreezeAll(context: Context, onComplete: (String) -> Unit) {
        if (!hasAdvancedPermission()) return
        viewModelScope.launch(Dispatchers.IO) {
            var count = 0
            _appList.value.filter { it.isFrozen }.forEach { 
                if (Shell.sh("pm enable ${it.packageName}").ok) count++
            }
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
                try {
                    val intent = context.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                    if (intent != null) context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (e: Exception) {}
            }
        } else {
            android.widget.Toast.makeText(context, "检测到手机未安装 Shizuku，请先去安装", android.widget.Toast.LENGTH_LONG).show()
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://github.com/RikkaApps/Shizuku/releases")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) {}
        }
    }
}
