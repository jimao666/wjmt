package com.suibian.sunfile

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.suibian.sunfile.data.Mt2
import com.suibian.sunfile.data.PrefsStore
import com.suibian.sunfile.ui.AppBackdrop
import com.suibian.sunfile.ui.FontBuiltinPrompt
import com.suibian.sunfile.ui.FontFirstRunDialog
import com.suibian.sunfile.ui.MainScreen
import com.suibian.sunfile.ui.theme.AppFont
import com.suibian.sunfile.ui.theme.SunDocumentTheme
import com.suibian.sunfile.util.Permissions
import java.io.File

class MainActivity : ComponentActivity() {

    /** 从「打开方式 / 分享到」送进来的文件，复制到缓存后交给文件列表打开 */
    private val incomingFile = mutableStateOf<File?>(null)
    private val incomingXiaojiText = mutableStateOf<String?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncoming(intent)
    }

    private fun handleIncoming(intent: Intent?) {
        if (intent == null) return
        if (intent.getBooleanExtra("open_xiaoji", false)) {
            incomingXiaojiText.value = intent.getStringExtra("xiaoji_text").orEmpty()
            return
        }
        val picked: Uri? = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
            Intent.ACTION_SEND_MULTIPLE ->
                @Suppress("DEPRECATION") intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.firstOrNull()
            else -> null
        }
        val uri = picked ?: return
        if (uri.scheme == "file") {
            uri.path?.let { p -> File(p).takeIf { it.exists() }?.let { incomingFile.value = it } }
            return
        }
        kotlin.concurrent.thread(name = "incoming-file", isDaemon = true) {
            val copied = runCatching {
                val name = queryName(uri) ?: "shared-${System.currentTimeMillis()}"
                val dir = File(cacheDir, "incoming").apply { mkdirs() }
                val out = File(dir, name.replace('/', '_'))
                contentResolver.openInputStream(uri)?.use { input ->
                    out.outputStream().use { input.copyTo(it) }
                }
                out.takeIf { it.length() > 0 }
            }.getOrNull()
            if (copied != null) incomingFile.value = copied
        }
    }

    private fun queryName(uri: Uri): String? = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIncoming(intent)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT
            ),
            navigationBarStyle = SystemBarStyle.auto(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT
            )
        )
        val activity = this
        Mt2.installCrashHandler(activity)
        // MT2 目录放在内部存储根目录，卸载后数据仍在；不可写时自动退到应用专属目录
        kotlin.concurrent.thread(name = "mt2-init", isDaemon = true) {
            runCatching { Mt2.ensure(activity) }
            // 图标映射表提前解析，列表首帧就不用等
            runCatching { com.suibian.sunfile.data.IconTheme.ensureLoaded(activity) }
            // 回收站 30 天到期清理，放在启动线程里，不占首帧
            runCatching { com.suibian.sunfile.data.Trash.purgeExpired(activity) }
            // 上次开着 MCP 服务的话，随应用一起恢复监听
            runCatching { com.suibian.sunfile.data.Mcp.autoStart(activity) }
            // 通道恢复要起进程验证，放后台，别让首帧等它
            runCatching {
                val p = PrefsStore.get(activity).prefs.value
                com.suibian.sunfile.data.Shell.suCommand = p.customSuCommand.ifBlank { "su" }
                if (p.autoStartService) com.suibian.sunfile.data.Shell.initDefault()
            }
        }
        val prefsStore = PrefsStore.get(activity)
        // 每次重新进入应用换一张壁纸：网络图源（图片 API）直接换随机种子，
        // 本地图源没有可选集合，保持原图不动，也不会白白重解码一次。
        runCatching {
            val p = prefsStore.prefs.value
            if (p.backdropEnabled && p.backdropSource.startsWith("http", true)) {
                prefsStore.update { it.copy(backdropBust = System.currentTimeMillis()) }
            }
        }
        // 字体只需解析一次，之后由主题重组带出去
        runCatching {
            val p = prefsStore.prefs.value
            AppFont.load(activity, p.fontMode, p.fontPath)
        }
        setContent {
            val prefs by prefsStore.prefs.collectAsStateWithLifecycle()
            val dark = prefs.themeMode.isDark(androidx.compose.foundation.isSystemInDarkTheme())
            val fontState = AppFont.current.value

            LaunchedEffect(prefs.fontMode, prefs.fontPath) {
                AppFont.load(activity, prefs.fontMode, prefs.fontPath)
            }

            // 顶栏在浅色模式下是浅蓝，状态栏图标必须转深色；深色模式反之。
            val lightBars = !dark
            SideEffect {
                WindowCompat.getInsetsController(activity.window, activity.window.decorView)
                    .isAppearanceLightStatusBars = lightBars
                WindowCompat.getInsetsController(activity.window, activity.window.decorView)
                    .isAppearanceLightNavigationBars = !dark
            }

            // 壁纸真的在显示时才让页面底色透过去，否则保持实底色（省一次离屏合成）
            val backdropOn by com.suibian.sunfile.data.Backdrop.state
                .collectAsStateWithLifecycle()
            val wallpaper = prefs.backdropEnabled &&
                prefs.backdropSource.isNotBlank() &&
                backdropOn.bitmap != null

            SunDocumentTheme(
                mode = prefs.themeMode,
                paletteId = prefs.paletteId,
                skinId = prefs.skinId,
                font = fontState,
                wallpaper = wallpaper
            ) {
                // 壁纸在页面之下，页面自身半透明，所以这层必须包住整个应用而不是某一页
                Box(Modifier.fillMaxSize()) {
                    AppBackdrop(
                        source = if (prefs.backdropEnabled) prefs.backdropSource else "",
                        bust = prefs.backdropBust,
                        blurDp = com.suibian.sunfile.ui.BackdropStrength.blurDp(prefs.backdropBlur)
                    )
                    var hasAccess by remember { mutableStateOf(Permissions.hasAllFilesAccess(activity)) }

                    val permissionLauncher = rememberLauncherForActivityResult(
                        ActivityResultContracts.RequestMultiplePermissions()
                    ) {
                        hasAccess = Permissions.hasAllFilesAccess(activity)
                    }

                    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
                        hasAccess = Permissions.hasAllFilesAccess(activity)
                    }

                    LaunchedEffect(Unit) {
                        if (!hasAccess && Permissions.needsRuntimeStoragePermission()) {
                            permissionLauncher.launch(Permissions.runtimeStoragePermissions())
                        }
                    }

                    MainScreen(
                        hasAccess = hasAccess,
                        initialOpen = incomingFile.value,
                        initialXiaojiText = incomingXiaojiText.value,
                        wallpaper = wallpaper,
                        onRequestAccess = {
                            if (Permissions.needsRuntimeStoragePermission()) {
                                permissionLauncher.launch(Permissions.runtimeStoragePermissions())
                            } else {
                                Permissions.openAllFilesAccessSettings(activity)
                            }
                        }
                    )

                    // 首次进入：选内置字体、系统字体，还是自己导入的字体
                    if (!prefs.fontAsked) {
                        FontFirstRunDialog()
                    } else if (!prefs.fontBuiltinPrompted && prefs.fontMode == "SYSTEM") {
                        // 老用户升级上来：内置字体是新增的，问一次要不要换
                        FontBuiltinPrompt()
                    }
                }
            }
        }
    }
}
