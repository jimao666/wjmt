package com.suibian.sunfile.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.ArrowForward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.MoveToInbox
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Sort
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.suibian.sunfile.BuildConfig
import com.suibian.sunfile.data.ArchivePath
import com.suibian.sunfile.data.FileEntry
import com.suibian.sunfile.data.FileKind
import com.suibian.sunfile.data.FileKinds
import com.suibian.sunfile.data.FileRepo
import com.suibian.sunfile.data.OpenMode
import com.suibian.sunfile.data.SortMode
import com.suibian.sunfile.data.StorageBook
import com.suibian.sunfile.data.NetworkMount
import com.suibian.sunfile.data.LocalMount
import com.suibian.sunfile.data.DEFAULT_GROUP
import com.suibian.sunfile.data.PathState
import com.suibian.sunfile.data.SafPath
import com.suibian.sunfile.data.SafRepo
import com.suibian.sunfile.data.Shell
import com.suibian.sunfile.ui.components.DrawCheck
import com.suibian.sunfile.ui.components.EmptyArt
import com.suibian.sunfile.ui.components.EmptyMood
import com.suibian.sunfile.ui.components.FolderDotsIcon
import com.suibian.sunfile.ui.components.HamburgerIcon
import com.suibian.sunfile.ui.components.MaterialFileIcon
import com.suibian.sunfile.ui.components.RollingNumber
import com.suibian.sunfile.ui.components.ShimmerList
import com.suibian.sunfile.ui.components.SunDialog
import com.suibian.sunfile.ui.components.FileTypeBadge
import com.suibian.sunfile.ui.components.iconOf
import com.suibian.sunfile.ui.components.pressScale
import com.suibian.sunfile.ui.components.tintOf
import com.suibian.sunfile.ui.theme.Motion
import com.suibian.sunfile.ui.theme.Mt
import com.suibian.sunfile.ui.theme.NumberStyle
import com.suibian.sunfile.ui.theme.SunColors
import com.suibian.sunfile.ui.theme.pageBackground
import com.suibian.sunfile.ui.theme.SunShapes
import com.suibian.sunfile.ui.theme.SunSkin
import com.suibian.sunfile.ui.theme.topBarBackground
import com.suibian.sunfile.ui.theme.PressMode
import com.suibian.sunfile.update.UpdateState
import com.suibian.sunfile.update.UpdateViewModel
import com.suibian.sunfile.util.Fmt
import com.suibian.sunfile.vm.EditorViewModel
import com.suibian.sunfile.vm.FileManagerViewModel
import com.suibian.sunfile.vm.PaneState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.input.nestedscroll.nestedScroll
import com.suibian.sunfile.ui.GodHandScreen
/**
 * 全局「定位并高亮」目标：新建、复制、解压、添加到压缩包之后，
 * 把刚出现的条目滚到可见位置并加底色。
 *
 * 两个面板的列表都监听它；[stamp] 每次写入都变，同一个路径再次产生也能重新触发。
 */
object WangJiScrollTarget {
    var path by androidx.compose.runtime.mutableStateOf<String?>(null)
        private set
    var stamp by androidx.compose.runtime.mutableIntStateOf(0)
        private set

    /** 指定要定位的条目；null 表示清掉高亮 */
    fun to(target: String?) {
        path = target
        stamp++
    }
}
/**
 * 路径栏最多保留的字符数。
 *
 * 取小一点：前面多折叠，只留下「最后一段 + 能放下的上级目录」，
 * 这样当前在哪一层始终看得见，字号也不会被压成小字。
 */
private const val PATH_TAIL_BUDGET = 24

/**
 * 只保留路径尾部：`/storage/emulated/0/a.zip/assets/css` → `…/a.zip/assets/css`；
 * 再深就继续折叠成 `…/assets/css`。
 *
 * 规则：
 * 1. 最后一段（当前目录名 / 文件名）一定要完整保留；
 * 2. 压缩包内路径优先带上包名，这样知道自己在哪个包里；
 * 3. 剩余预算从后往前按完整目录段填充。
 */
private fun tailOf(path: String, budget: Int): String {
    if (path.length <= budget) return path
    val parts = path.trim('/').split('/').filter { it.isNotEmpty() }
    if (parts.isEmpty()) return path

    // 压缩包路径：优先从包名开始算
    val zipIndex = parts.indexOfLast {
        it.endsWith(".zip", true) || it.endsWith(".7z", true) || it.endsWith(".rar", true) ||
            it.endsWith(".tar", true) || it.endsWith(".tgz", true) || it.endsWith(".gz", true)
    }
    val source = if (zipIndex >= 0) parts.drop(zipIndex) else parts

    // 最后一段必须保留；放不下就截断它
    var tail = source.last()
    if (tail.length + 2 > budget) {
        return "…/" + tail.take((budget - 2).coerceAtLeast(1))
    }
    for (i in source.size - 2 downTo 0) {
        val next = "${source[i]}/$tail"
        if (next.length + 2 > budget) break
        tail = next
    }
    return "…/$tail"
}

sealed interface Page {
    data object Files : Page
    data object Search : Page
    data object Settings : Page
    data object Terminal : Page
    data object Changelog : Page
    data object Trash : Page
    data object Saf : Page
    data object SysInfo : Page
    data object Plugins : Page
    data object Mcp : Page
    data object Inspect : Page
    data object MtPlugins : Page
    data object Apps : Page
    data object Remote : Page
    data object Network : Page
    data object Signing : Page
    data object SmaliRef : Page
    data object Passwords : Page
    data object Stream : Page
    data object Payload : Page
    data object ColorPick : Page
    data object Music : Page
    data object Thanks : Page
    data object Xiaoji : Page
data object GodHand : Page // 👈 加上这行
    /** 编辑器：真正的页面，不是盖在文件列表上的浮层 */
    data object EditorPage : Page

    /** 查看器：同样按页面走，进入/退出都参与返回栈 */
    data object ViewerPage : Page
}

/** 内置全屏查看器 */
private sealed interface Viewer {
    data class Hex(val file: File) : Viewer
    data class Image(val file: File, val playlist: List<File>) : Viewer
    data class Audio(val file: File, val playlist: List<File>) : Viewer
    data class Video(val file: File, val playlist: List<File>) : Viewer
    data class Doc(val file: File) : Viewer
    data class Pdf(val file: File) : Viewer
    data class Compare(val left: File, val right: File) : Viewer
    data class Storage(val root: File) : Viewer
    data class Sqlite(val file: File) : Viewer
    data class ProjectReplace(val root: File) : Viewer
    data class Git(val root: File) : Viewer
    data class Reverse(val file: File, val tab: Int = 0) : Viewer
    data class Arsc(val source: ArscSource) : Viewer
    data class AxmlEdit(val file: File, val entry: String = "AndroidManifest.xml") : Viewer
    data class Smali(val file: File) : Viewer
    data class NinePatch(val file: File) : Viewer
    data class Web(val file: File) : Viewer
    data class Xml(val file: File) : Viewer
    data class FontFile(val file: File) : Viewer
    data class Apks(val file: File) : Viewer
    data class ClassFile(val file: File) : Viewer
    data class Script(val file: File) : Viewer
    data class PluginFile(val file: File) : Viewer
    data class ComparePick(val source: File) : Viewer
}

@Composable
fun MainScreen(
    hasAccess: Boolean,
    onRequestAccess: () -> Unit,
    initialOpen: File? = null,
    /** 从编辑器选区传给小记 AI 的文本 */
    initialXiaojiText: String? = null,
    /** 壁纸在显示时根节点不再铺实底，交给下面的壁纸层透上来 */
    wallpaper: Boolean = false,
    vm: FileManagerViewModel = viewModel(),
    updateVm: UpdateViewModel = viewModel(),
    editorVm: EditorViewModel = viewModel()
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var previousAllFilesAccess by remember { mutableStateOf(hasAccess) }
    val drawerState = rememberDrawerState(DrawerValue.Closed)

    val panes by vm.panes.collectAsStateWithLifecycle()
    val active by vm.active.collectAsStateWithLifecycle()
    val storage by vm.storage.collectAsStateWithLifecycle()
    val prefs by vm.prefsStore.prefs.collectAsStateWithLifecycle()
    val clipboard by vm.clipboard.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    // 解压 / 打包 / 添加到压缩包的实时日志
    val archiveJob by vm.archiveJob.collectAsStateWithLifecycle()
    val searchState by vm.search.collectAsStateWithLifecycle()
    val updateState by updateVm.state.collectAsStateWithLifecycle()
    val updateTick by vm.updateTick.collectAsStateWithLifecycle()

    val pane = panes[active]
    val snackbarHost = remember { SnackbarHostState() }
    // Keep both panes' directory positions alive while an editor/viewer replaces FilesPage.
    val scrollMemory = remember { mutableMapOf<Pair<Int, String>, Pair<Int, Int>>() }
    // 在组合上下文中读一次，供下方非 @Composable 的点击回调使用
    val darkNow = SunColors.dark

    // 列表密度与时间格式：设置一改这里立刻反映到每一行
    SideEffect {
        BottomBarStyle.extra = if (prefs.bottomBarExtra) prefs.bottomBarPadding.dp else 0.dp
        com.suibian.sunfile.data.Shell.suCommand = prefs.customSuCommand.ifBlank { "su" }
        com.suibian.sunfile.ui.components.Thumbs.enabled = prefs.externalThumbs
        ListStyleHolder.style = ListStyle(
            rowHeight = when (prefs.fileListSize) {
                -1 -> Mt.RowHeight - 8.dp
                1 -> Mt.RowHeight + 12.dp
                else -> Mt.RowHeight
            },
            nameLines = prefs.fileNameMaxLines,
            dateFormat = prefs.dateFormat,
            timeByCreated = prefs.timeByCreated
        )
    }

    // 页面用真正的返回栈：从侧栏进工具、从设置进子页，按返回都回到「进来之前」的地方
    var pageStack by remember { mutableStateOf<List<Page>>(listOf(Page.Files)) }
    val page = pageStack.last()
    fun go(next: Page) {
        if (next == page) return
        // 查看器与编辑器是同一层的两种形态：从预览直接进编辑时替换栈顶，
        // 不要压栈，否则返回一次只退到预览，看起来像两个页面重叠。
        val replaceTop = next == Page.EditorPage && page == Page.ViewerPage ||
            next == Page.ViewerPage && page == Page.EditorPage
        pageStack = when {
            next == Page.Files -> listOf(Page.Files)
            replaceTop -> pageStack.dropLast(1) + next
            else -> pageStack + next
        }
    }
    fun goBack() {
        pageStack = if (pageStack.size > 1) pageStack.dropLast(1) else pageStack
    }

    /** 回到文件列表（清空整条返回栈，用于「关闭当前文档」这类一次性收口） */
    fun backToFiles() {
        pageStack = listOf(Page.Files)
    }
    var overflowOpen by remember { mutableStateOf(false) }
    var xiaojiInitialText by remember { mutableStateOf("") }
    var xiaojiRequest by remember { mutableStateOf(0) }
    var sheet by remember { mutableStateOf<SheetKind?>(null) }
    var dialog by remember { mutableStateOf<DialogKind?>(null) }
    // 解压冲突策略：跟随设置，弹窗里改一次只对本次生效
    var extractPolicy by remember { mutableStateOf(prefs.archiveConflict) }
    // 添加弹窗：压缩级别与更新方式
    var addLevel by remember { androidx.compose.runtime.mutableIntStateOf(6) }
    var addMode by remember { mutableStateOf(com.suibian.sunfile.data.UpdateMode.REPLACE_ALL) }
    var editorTarget by remember { mutableStateOf<File?>(null) }
    var editorLine by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    var editorOrigin by remember { mutableStateOf(Offset.Zero) }
    var viewer by remember { mutableStateOf<Viewer?>(null) }
    var openWithTarget by remember { mutableStateOf<File?>(null) }
    var openFailure by remember { mutableStateOf<File?>(null) }
    var contextMenu by remember { mutableStateOf<Pair<FileEntry, Offset>?>(null) }
    var trashTick by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    var safPath by remember { mutableStateOf("primary:Android/data") }
    var pluginOutput by remember { mutableStateOf<String?>(null) }
    // 包内条目用编辑器打开时记下来源，关闭编辑器后按设置写回或询问一次；
    // 双面板里不再有单独的压缩包页面，写回目标始终是这条条目所属的包。
    var zipEdit by remember { mutableStateOf<ZipEdit?>(null) }
    // 从包里点开的预览副本 → (所属压缩包, 包内条目名)。编辑副本就等于编辑那个条目。
    // 用 map 而不是单个变量：查看器栈里可能同时存在多个包的预览副本。
    val archivePreviews = remember { mutableMapOf<String, Pair<File, String>>() }
    // 打开加密压缩包时先要口令；输对了进包，输错了留在原地重试
    var zipPasswordRequest by remember { mutableStateOf<File?>(null) }
    // 密码框是从「预览条目」触发的：输对后要先重试这次预览，而不是只把包打开
    var zipPasswordPromptOrigin by remember { mutableStateOf<String?>(null) }
    var archivePendingWrite by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    var searchOpen by remember { mutableStateOf(false) }
    var storeDialog by remember { mutableStateOf<StorageDialog?>(null) }
    var networkMount by remember { mutableStateOf<NetworkMount?>(null) }
    var installTarget by remember { mutableStateOf<File?>(null) }
    var installBusy by remember { mutableStateOf(false) }
    val installProgress = remember { kotlinx.coroutines.flow.MutableStateFlow(-1f) }
    var toolPicker by remember { mutableStateOf(false) }
    // 音乐播放器是一个弹窗，不再占一个工具页
    var musicOpen by remember { mutableStateOf(false) }
    var networkToolsOpen by remember { mutableStateOf(false) }
    var signingImport by remember { mutableStateOf<File?>(null) }
    // 文件加密的目标（多选时是整批）
    var pqSealTarget by remember { mutableStateOf<List<String>?>(null) }
    // 打开加密文件时先要口令
    var sealOpen by remember { mutableStateOf<File?>(null) }
    var externalPick by remember { mutableStateOf<File?>(null) }
    // 走 SAF 浏览的目录：path 为空时用 label 当标题
    var safTree by remember { mutableStateOf<Uri?>(null) }
    var safLabel by remember { mutableStateOf("Android/data") }

    /*
     * 系统目录选择器。
     *
     * 关键在于不能把 docId 硬拼成 /storage/<docId>：那只对系统「内部存储」这个提供者成立。
     * Termux 之类第三方提供者的 docId 是 data/data/com.termux/files/home，
     * 拼出来就是一条不存在的路径，点开只会说「目录不存在」。
     * 这里先用 SafPath 做有把握的换算，再拿 shell 确认这条路径是不是真的存在；
     * 换不出来就只记 SAF 授权，浏览时走 SAF 通道，不落地任何假路径。
     */
    val folderPicker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        SafRepo.take(context, uri)
        val doc = androidx.documentfile.provider.DocumentFile.fromTreeUri(context, uri)
        val name = doc?.name ?: "外部目录"
        val docId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull().orEmpty()
        val guessed = SafPath.toRealPath(uri.authority, docId)
        scope.launch {
            val state = withContext(Dispatchers.IO) {
                guessed?.let { Shell.probe(it) } ?: PathState.MISSING
            }
            // 只有真能找到的路径才落地；找不到说明这个提供者的目录只能用 SAF 访问
            val real = guessed?.takeIf { state != PathState.MISSING }
            val ok = StorageBook.addLocal(name, real ?: "", uri.toString())
            Toast.makeText(
                context,
                when {
                    !ok -> "该目录已在列表中"
                    real == null -> "已添加 $name（走 SAF 授权）"
                    else -> "已添加 $name"
                },
                Toast.LENGTH_SHORT
            ).show()
        }
    }
    // 查看器栈：从压缩包、打开方式里再点开一个文件时压栈，返回时逐层退回。
    // 以前是「先清空 viewer 再打开」，中间必然闪一次空页面，还会和新页面重叠一帧。
    var viewerStack by remember { mutableStateOf<List<Viewer>>(emptyList()) }

    LaunchedEffect(Unit) {
        StorageBook.ensure(context)
        vm.init()
        // 上次已经授过 Shizuku 的话，这里静默恢复，不必让用户再点一次
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            if (com.suibian.sunfile.data.ShizukuBridge.usable()) {
                com.suibian.sunfile.data.Shell.requestShizuku()
            }
        }
    }

    // 用户从系统设置授予/撤销「所有文件访问」后，Activity 会在 ON_RESUME 更新 hasAccess。
    // 只在权限由无到有时重读两栏，避免普通重组或启动时重复枚举。
    LaunchedEffect(hasAccess) {
        val grantedNow = hasAccess && !previousAllFilesAccess
        previousAllFilesAccess = hasAccess
        if (grantedNow) {
            if (!vm.isInitialized) vm.init()
            vm.refreshAll()
        }
    }

    // 编辑器里的「小记 AI」入口通过桥接对象回到这里的页面导航。
    // 保留编辑器页面在返回栈里：从小记返回时回到原来的编辑位置，而不是白屏。
    DisposableEffect(Unit) {
        XiaojiEntry.onOpen = { text ->
            xiaojiInitialText = text
            xiaojiRequest++
            go(Page.Xiaoji)
        }
        onDispose { XiaojiEntry.onOpen = null }
    }

    // Shizuku 的授权框由它自己弹，结果在这里统一收口：
    // 授权成功后立刻把文件操作切到 Shizuku 引擎，并重读当前目录。
    DisposableEffect(Unit) {
        val listener: (Boolean) -> Unit = { granted ->
            if (granted) {
                scope.launch {
                    val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        com.suibian.sunfile.data.Shell.requestShizuku()
                    }
                    Toast.makeText(
                        context,
                        if (ok) "Shizuku 已接管，可读取根目录" else "Shizuku 通道不可用",
                        Toast.LENGTH_SHORT
                    ).show()
                    if (ok) vm.refreshAll()
                }
            }
        }
        com.suibian.sunfile.data.ShizukuBridge.addResultListener(listener)
        onDispose { com.suibian.sunfile.data.ShizukuBridge.removeResultListener(listener) }
    }

    LaunchedEffect(updateTick) {
        if (updateTick > 0) updateVm.check(silent = false, useAccelerator = prefs.useAccelerator)
    }

    LaunchedEffect(Unit) {
        if (prefs.autoCheckUpdate) {
            delay(1600)
            updateVm.check(silent = true, useAccelerator = prefs.useAccelerator)
        }
    }

    LaunchedEffect(Unit) {
        vm.messages.collect { snackbarHost.showSnackbar(it) }
    }

    var exitArmed by remember { mutableStateOf(false) }
    LaunchedEffect(exitArmed) {
        if (exitArmed) {
            delay(2000)
            exitArmed = false
        }
    }

    BackHandler(enabled = drawerState.isOpen) { scope.launch { drawerState.close() } }
    BackHandler(
        enabled = drawerState.isClosed && page != Page.Files &&
            page != Page.EditorPage && page != Page.ViewerPage
    ) { goBack() }
    BackHandler(enabled = drawerState.isClosed && page == Page.Files && pane.selectionMode) {
        vm.clearSelection()
    }
    // 聚焦栏内按返回：先回上一级，只有在根目录才退出
    BackHandler(enabled = drawerState.isClosed && page == Page.Files && !pane.selectionMode) {
        if (pane.canUp) {
            vm.goUp()
        } else if (archivePendingWrite != null && prefs.archiveExitWarn) {
            // 有改动还没写回压缩包：先提醒一次，避免直接退出丢掉编辑结果
            Toast.makeText(context, "压缩包还有改动未写回，请先确认写回", Toast.LENGTH_SHORT).show()
        } else if (exitArmed) {
            (context as? android.app.Activity)?.finish()
        } else {
            exitArmed = true
            Toast.makeText(context, "再按一次退出", Toast.LENGTH_SHORT).show()
        }
    }

    // 同一目录下的同类文件，供查看器左右滑动切换
    fun playlistOf(file: File, kind: FileKind): List<File> {
        val list = panes[active].entries
            .filter { !it.isDir && FileKinds.kindOfName(it.name) == kind }
            .map { it.file }
        return if (list.any { it.absolutePath == file.absolutePath }) list else listOf(file)
    }

    /**
     * 关闭当前查看器：栈里还有上一层就退回去（压缩包 → 条目预览 → 上一层），
     * 否则离开查看器页面回到文件列表。整个过程只有一次页面切换，不会空白。
     */
    fun closeViewer() {
        val back = viewerStack.lastOrNull()
        if (back != null) {
            viewerStack = viewerStack.dropLast(1)
            viewer = back
            return
        }
        viewer = null
        // 只弹掉查看器页本身；不要无条件 goBack，否则会把底下的编辑页/文件页一起退掉
        if (page == Page.ViewerPage) {
            pageStack = pageStack.dropLastWhile { it == Page.ViewerPage }
                .ifEmpty { listOf(Page.Files) }
        }
    }

    // 查看器兜底：个别查看器内部没有返回处理，这里保证一定能退出来
    BackHandler(enabled = drawerState.isClosed && page == Page.ViewerPage) { closeViewer() }

    /** 显示一个查看器；底下已经有查看器时先压栈，返回可逐层退回 */
    fun showViewer(next: Viewer) {
        val current = viewer
        // 只在「查看器里再开查看器」时压栈；在编辑页打开预览属于换页面，
        // 不应把旧 viewer 留在栈上，否则返回时会叠层。
        if (current != null && page == Page.ViewerPage) {
            viewerStack = viewerStack + current
        }
        viewer = next
    }

    /**
     * 这个包是否需要口令才能打开。
     *
     * 按格式分开判断，每种都只捕获自己的异常：
     * - ZIP：zip4j 的条目加密标记
     * - 7z：列不出条目，或读首条报密码错
     * - RAR：isEncrypted，或打开时抛密码异常
     * 检测本身失败（比如文件损坏）时返回 false，让它按普通包去打开并显示具体错误。
     */
    fun archiveNeedsPassword(file: File): Boolean = runCatching {
        com.suibian.sunfile.data.Archives.needsPassword(file)
    }.getOrDefault(false)

    /**
     * 在当前栏里打开压缩包。
     *
     * 压缩包不再是单独的页面/浮层：把这一栏的路径指向压缩包本身，
     * 之后前进、后退、选中、长按菜单都走和普通目录同一套列表逻辑。
     */
    fun openArchiveInPane(file: File) {
        // 加密包在双面板里也要能进：先要一次口令，其余和普通包完全一样。
        // 注意这里不能把整个判断塞进一个 getOrDefault(false)：7z / rar 的检测会抛
        // 密码相关异常，一旦被吞掉就变成「不需要密码」，进去自然是空的。
        if (vm.archivePasswordOf(file) == null && archiveNeedsPassword(file)) {
            zipPasswordRequest = file
            return
        }
        viewer = null
        viewerStack = emptyList()
        if (page == Page.ViewerPage || page == Page.EditorPage) backToFiles()
        vm.openArchive(file, active)
    }

    fun openWith(file: File, mode: OpenMode, origin: Offset = Offset.Zero) {
        val ext = FileKinds.extensionOf(file)
        // 矢量图与网页：用 WebView 渲染，比当文本打开更接近真实效果。
        // 只接管 HTML / SVG 两种模式，别的模式（比如对比、十六进制）仍走自己的路。
        if (mode == OpenMode.HTML || mode == OpenMode.SVG) {
            showViewer(Viewer.Web(file))
            return
        }
        when (mode) {
            OpenMode.HTML, OpenMode.SVG -> showViewer(Viewer.Web(file))
            OpenMode.XML -> showViewer(Viewer.Xml(file))
            OpenMode.FONT -> showViewer(Viewer.FontFile(file))
            OpenMode.APKS -> showViewer(Viewer.Apks(file))
            OpenMode.CLASS -> showViewer(Viewer.ClassFile(file))
            OpenMode.SCRIPT -> showViewer(Viewer.Script(file))
            OpenMode.PLUGIN -> showViewer(Viewer.PluginFile(file))
            OpenMode.COMPARE -> showViewer(Viewer.ComparePick(file))
            // Jar 与普通压缩包同构：浏览条目、点开、解压都对
            OpenMode.JAR -> openArchiveInPane(file)
            // 签名：APK 用内置密钥签名到同目录；keystore 走签名库导入
            OpenMode.SIGN -> {
                val name = file.name.lowercase()
                if (name.endsWith(".apk")) {
                    scope.launch {
                        val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            com.suibian.sunfile.data.ApkSign.signToSibling(context, file)
                        }
                        Toast.makeText(context, r.message, Toast.LENGTH_LONG).show()
                        vm.refreshAll()
                    }
                } else {
                    signingImport = file
                }
            }
            OpenMode.TEXT -> {
                editorOrigin = origin
                editorTarget = file
            }
            OpenMode.HEX -> showViewer(Viewer.Hex(file))
            OpenMode.IMAGE -> showViewer(Viewer.Image(file, playlistOf(file, FileKind.IMAGE)))
            OpenMode.AUDIO -> showViewer(Viewer.Audio(file, playlistOf(file, FileKind.AUDIO)))
            OpenMode.VIDEO -> showViewer(Viewer.Video(file, playlistOf(file, FileKind.VIDEO)))
            OpenMode.DOCUMENT -> showViewer(Viewer.Doc(file))
            OpenMode.PDF -> showViewer(Viewer.Pdf(file))
            OpenMode.ARCHIVE -> openArchiveInPane(file)
            OpenMode.AXML -> showViewer(Viewer.Reverse(file, 1))
            OpenMode.DEX -> showViewer(Viewer.Reverse(file, 2))
            OpenMode.INFO -> showViewer(Viewer.Reverse(file, 0))
            OpenMode.ARSC -> showViewer(Viewer.Arsc(
                if (file.name.lowercase().endsWith(".apk")) ArscSource(file, "resources.arsc")
                else ArscSource(file)
            ))
            OpenMode.NINEPATCH -> showViewer(Viewer.NinePatch(file))
            OpenMode.AXML_EDIT -> showViewer(Viewer.AxmlEdit(file))
            OpenMode.SMALI -> showViewer(Viewer.Smali(file))
            OpenMode.SQLITE -> showViewer(Viewer.Sqlite(file))
            // 「用其他应用打开」：先给出完整应用列表，而不是只交给系统那一个窄选择器
            OpenMode.EXTERNAL -> externalPick = file
        }
    }

    fun openFile(file: File, origin: Offset) {
        // 加密容器：先要口令，解开后再按普通文件打开
        if (com.suibian.sunfile.data.crypto.PqSeal.isSealed(file)) {
            sealOpen = file
            return
        }
        val ext = FileKinds.extensionOf(file)
        if (file.name.lowercase().endsWith(".9.png")) {
            showViewer(Viewer.NinePatch(file))
            return
        }
        // 网页 / Markdown 由设置决定：询问、直接预览、直接编辑
        if (ext in setOf("html", "htm", "xhtml", "md", "markdown")) {
            when (prefs.htmlMode) {
                "PREVIEW" -> {
                    showViewer(Viewer.Web(file))
                    return
                }
                "EDIT" -> {
                    editorOrigin = origin
                    editorTarget = file
                    return
                }
            }
        }
        val remembered = prefs.openWith[ext]
        // 早期版本把 Office / 压缩包记成了「用其他应用打开」，这些旧记忆一律作废
        val stale = remembered == OpenMode.EXTERNAL &&
            (FileKinds.isDocumentReadable(file) || FileKinds.isZipReadable(file))
        val mode = (if (stale) null else remembered) ?: FileKinds.defaultMode(file)
        if (mode == null) {
            openWithTarget = file
        } else {
            openWith(file, mode, origin)
        }
    }

    /** 从文件列表/搜索结果打开 */
    fun openFromList(file: File, origin: Offset) {
        openFile(file, origin)
    }

    fun openArchiveEntry(entry: FileEntry, origin: Offset) {
        // 包内条目的路径就是「包文件路径/包内路径」，当前栏的 archive 就是那个包
        val zip = vm.archiveOfPane(active) ?: return
        val inner = ArchivePath.insideOf(zip, entry.path) ?: return
        if (inner.isEmpty()) return
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    // 直接流式解压到私有缓存，避免 readEntry 的内存上限导致大文件被静默截断。
                    val dir = File(context.cacheDir, "archive-preview/${System.nanoTime()}")
                    dir.mkdirs()
                    vm.readArchiveEntryForPreview(zip, inner, dir)
                }
            }.onSuccess { preview ->
                archivePreviews[preview.absolutePath] = zip to inner
                openFromList(preview, origin)
            }
                .onFailure { error ->
                    val required = error as? FileManagerViewModel.ArchivePasswordRequired
                    if (required != null) {
                        zipPasswordPromptOrigin = entry.path
                        zipPasswordRequest = required.archive
                    } else {
                        Toast.makeText(context, "无法预览压缩包条目：${error.message}", Toast.LENGTH_LONG).show()
                    }
                }
        }
    }

    /*
     * 打开文件即「进入页面」。
     *
     * 以前编辑器与查看器是盖在文件列表上的全屏浮层：没有页面过渡、返回不走栈，
     * 更要紧的是它们铺的是实底色 —— 底下那层壁纸完全看不见。
     * 现在改成两个真正的 Page，赋完值由这两个 effect 推进返回栈。
     */
    // 查看器与编辑器是互斥的两个页面：同一时刻只推进其中一个。
    // 以前两个 effect 各自 go()，预览转编辑时会同时往栈里压 ViewerPage 和 EditorPage，
    // 返回后两层叠在一起；这里让编辑器优先，并在切页时清掉另一边。
    LaunchedEffect(viewer, editorTarget, page) {
        if (editorTarget != null) {
            if (viewer != null) {
                viewer = null
                viewerStack = emptyList()
            }
            if (page != Page.EditorPage) go(Page.EditorPage)
        } else if (viewer != null && page != Page.ViewerPage) {
            go(Page.ViewerPage)
        }
    }
    // 编辑的是从压缩包解出来的预览副本时，记下它属于哪个包的哪个条目：
    // 关闭编辑器后就能按设置自动写回，或弹一次确认。
    // 预览页的「编辑」没有经过 openFile，所以这里手动补一次登记，否则改动不会写回原包。
    LaunchedEffect(editorTarget) {
        val file = editorTarget ?: return@LaunchedEffect
        val owner = archivePreviews[file.absolutePath] ?: return@LaunchedEffect
        val hash = withContext(Dispatchers.IO) { runCatching { hashOf(file) }.getOrDefault("") }
        zipEdit = ZipEdit(owner.first, owner.second, file, hash)
    }

    // 从其他应用「打开 / 分享」进来的文件：等目录初始化完再打开
    LaunchedEffect(initialOpen) {
        val f = initialOpen ?: return@LaunchedEffect
        if (!f.exists()) return@LaunchedEffect
        delay(260)
        openFromList(f, Offset.Zero)
    }
    LaunchedEffect(initialXiaojiText) {
        val text = initialXiaojiText ?: return@LaunchedEffect
        if (text.isNotEmpty()) {
            xiaojiInitialText = text
            xiaojiRequest++
            go(Page.Xiaoji)
        }
    }

    fun copyPath(path: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("path", path))
        Toast.makeText(context, "路径已复制", Toast.LENGTH_SHORT).show()
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = drawerState.isOpen,
        drawerContent = {
            val store by StorageBook.config.collectAsStateWithLifecycle()
            ModalDrawerSheet(
                drawerContainerColor = SunColors.TopBar,
                drawerShape = RoundedCornerShape(topEnd = 18.dp, bottomEnd = 18.dp),
                modifier = Modifier.width(298.dp)
            ) {
                SidebarContent(
                    currentPath = pane.path,
                    dark = darkNow,
                    themeMode = prefs.themeMode,
                    locals = store.locals,
                    networks = store.networks,
                    bookmarks = prefs.bookmarks,
                    showBookmarks = prefs.sidebarBookmarks,
                    tools = AppTool.resolve(prefs.sidebarTools),
                    onNavigate = { path ->
                        vm.navigate(path)
                        go(Page.Files)
                        scope.launch { drawerState.close() }
                    },
                    /*
                     * 打开一条本地存储。
                     * 带 SAF 授权的：内部存储这种普通 API 读得到，就走普通列表（复制、压缩全都能用）；
                     * Termux 家目录这种读不到的，走 SAF 浏览 —— 授权通道能读，而 File API 永远不行。
                     */
                    onOpenLocal = { mount ->
                        val target = mount.path
                        val uri = mount.uri
                        scope.launch { drawerState.close() }
                        if (uri.isBlank()) {
                            vm.navigate(target)
                            go(Page.Files)
                        } else {
                            scope.launch {
                                // 普通身份读得到 → 走普通列表；有 Root 且 shell 确认是目录 → 也走普通列表，
                                // 这样 /data/data 这类目录还能用复制、压缩、改权限这些完整操作
                                val direct = withContext(Dispatchers.IO) {
                                    FileRepo.canBrowse(target) ||
                                        (Shell.rootAvailable && Shell.probe(target) == PathState.DIR)
                                }
                                if (direct) {
                                    vm.navigate(target)
                                } else {
                                    safTree = Uri.parse(uri)
                                    safLabel = mount.name
                                    safPath = ""
                                }
                                go(Page.Files.takeIf { direct } ?: Page.Saf)
                            }
                        }
                    },
                    onToggleTheme = { center ->
                        val target = if (darkNow) {
                            com.suibian.sunfile.ui.theme.ThemeMode.LIGHT
                        } else {
                            com.suibian.sunfile.ui.theme.ThemeMode.DARK
                        }
                        // 用「将要变成的那套主题」的底色做扩散圆：铺满的一刻再换主题，
                        // 中间不会出现旧配色一闪而过的接缝。
                        // 扩散圆用「即将变成的那套配色」的底色，换族之后也不会闪别的颜色
                        val cover = com.suibian.sunfile.ui.theme.Palettes
                            .of(prefs.paletteId, !darkNow).Bg.copy(alpha = 1f)
                        com.suibian.sunfile.ui.theme.ThemeReveal.play(center, cover) {
                            vm.prefsStore.setThemeMode(target)
                        }
                    },
                    onFollowSystem = {
                        vm.prefsStore.setThemeMode(com.suibian.sunfile.ui.theme.ThemeMode.SYSTEM)
                    },
                    onAddLocal = { storeDialog = StorageDialog.AddLocal },
                    onAddNetwork = { storeDialog = StorageDialog.AddNetwork },
                    onManageGroups = { storeDialog = StorageDialog.ManageGroups },
                    onManageTools = { toolPicker = true },
                    onNetworkTools = { networkToolsOpen = true },
                    onSettings = { go(Page.Settings); scope.launch { drawerState.close() } },
                    onOpenTool = { tool ->
                        when {
                            // 音乐播放器是弹窗，不占页面栈
                            tool == AppTool.MUSIC -> musicOpen = true
                            tool == AppTool.XIAOJI -> go(Page.Xiaoji)
                            tool == AppTool.EDITOR -> {
                                val tmp = File(context.cacheDir, "未命名-${System.currentTimeMillis() / 1000}.txt")
                                runCatching { tmp.createNewFile() }
                                editorOrigin = Offset.Zero
                                editorTarget = tmp
                                go(Page.Files)
                            }
                            else -> go(toolPage(tool))
                        }
                        scope.launch { drawerState.close() }
                    },
                    onOpenNetwork = { net ->
                        networkMount = net
                        go(Page.Network)
                        scope.launch { drawerState.close() }
                    },
                    onRemoveLocal = { StorageBook.removeLocal(it) },
                    onRemoveNetwork = { StorageBook.removeNetwork(it.uri) },
                    onOpenBookmark = { path ->
                        vm.navigate(path)
                        go(Page.Files)
                        scope.launch { drawerState.close() }
                    }
                )
            }
        }
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(if (wallpaper) Color.Transparent else SunColors.Bg)
        ) {
            AnimatedContent(
                targetState = page,
                transitionSpec = {
                    if (targetState != Page.Files) {
                        (slideInHorizontally(tween(Motion.Slow, easing = Motion.EaseOut)) { it / 8 } + fadeIn(tween(Motion.Base))) togetherWith
                            fadeOut(tween(Motion.Fast))
                    } else {
                        fadeIn(tween(Motion.Base)) togetherWith
                            (slideOutHorizontally(tween(Motion.Slow, easing = Motion.EaseIn)) { it / 8 } + fadeOut(tween(Motion.Base)))
                    }
                },
                label = "page"
            ) { target ->
                when (target) {
                    Page.Files -> FilesPage(
                        panes = panes,
                        active = active,
                        scrollMemory = scrollMemory,
                        hasAccess = hasAccess,
                        storageUsed = storage?.used ?: 0L,
                        storageTotal = storage?.total ?: 0L,
                        clipboardCount = clipboard.paths.size,
                        bookmarks = prefs.bookmarks,
                        showHidden = prefs.showHidden,
                        overflowOpen = overflowOpen,
                        drawerOpen = drawerState.isOpen,
                        onRequestAccess = onRequestAccess,
                        onOpenDrawer = { scope.launch { drawerState.open() } },
                        onOverflowChange = { overflowOpen = it },
                        onActivate = { vm.setActive(it) },
                        onPathClick = { sheet = SheetKind.Path },
                        onOpenEntry = { index, entry, origin ->
                            vm.setActive(index)
                            // 包内条目与本地文件同一套规则：目录就进去，文件就打开。
                            // 目录一律用它自己记录的那条路径进，不依赖列表当前所在层。
                            if (entry.isDir) {
                                // 目录路径本身就是「包内上一层」拼出来的真实路径，直接进即可
                                vm.open(index, entry.path)
                            } else if (panes[index].archive != null) {
                                // 这一栏在包里：文件先解到缓存再打开
                                openArchiveEntry(entry, origin)
                            } else if (FileKinds.isZipReadable(entry.file)) {
                                openArchiveInPane(entry.file)
                            } else {
                                openFromList(entry.file, origin)
                            }
                        },
                        onLongPress = { index, entry, origin ->
                            vm.setActive(index)
                            contextMenu = entry to origin
                        },
                        onToggleSelect = { index, entry ->
                            vm.setActive(index)
                            vm.toggleSelect(entry, index)
                        },
                        onUp = { index -> vm.goUp(index) },
                        onRefresh = { index -> vm.refreshPane(index) },
                        onToggleBookmark = { path -> vm.toggleBookmark(path) },
                        onBack = { vm.goBack() },
                        onForward = { vm.goForward() },
                        onNew = { sheet = SheetKind.New },
                        onSwap = { vm.swapPanes() },
                        onSync = { vm.syncPanes() },
                        onSelectionCopy = { vm.setClipboard(false) },
                        onSelectionCut = { vm.setClipboard(true) },
                        // 压缩包那一栏的批量删除/改名要走包编辑接口，不能拿虚拟路径当本地文件删
                        onSelectionDelete = {
                            val zip = pane.archive?.file
                            if (zip != null) {
                                val names = pane.selected.mapNotNull { path ->
                                    ArchivePath.insideOf(zip, path)?.ifEmpty { null }
                                }
                                if (names.isNotEmpty()) dialog = DialogKind.ArchiveDelete(zip, names, active)
                            } else {
                                dialog = DialogKind.Delete(pane.selected.toList())
                            }
                        },
                        onSelectionRename = {
                            val one = pane.selected.singleOrNull()
                            if (one != null) {
                                val zip = pane.archive?.file
                                val entryName = zip?.let { ArchivePath.insideOf(it, one) }?.ifEmpty { null }
                                if (zip != null && entryName != null) {
                                    dialog = DialogKind.ZipRename(zip, entryName)
                                } else {
                                    dialog = DialogKind.Rename(File(one))
                                }
                            }
                        },
                        onClearSelection = { vm.clearSelection() },
                        // 顶栏工具
                        onRefreshActive = { vm.refresh() },
                        onSearch = { vm.openSearch(); searchOpen = true },
                        onSort = { sheet = SheetKind.Sort },
                        onSelectAll = { vm.selectAll() },
                        onInvertSelection = { vm.invertSelection() },
                        onToggleHidden = { vm.toggleHidden() },
                        onSettings = { go(Page.Settings) },
                        onCheckUpdate = { updateVm.check(silent = false, useAccelerator = prefs.useAccelerator) },
                        // 粘贴完成后由 VM 负责刷新、滚动并高亮新条目，这里不再猜「最后一个」
                        onPaste = { vm.paste() },
                        onProperties = {
                            pane.selected.singleOrNull()?.let { dialog = DialogKind.Properties(File(it)) }
                        },
                        // 包内条目不能再打包，也不能批量改名（顶栏工具条同样按栏类型收起）
                        onCompressSelection = { if (pane.archive == null) dialog = DialogKind.Compress(pane.selected.toList()) },
                        onBatchRename = { if (pane.archive == null) dialog = DialogKind.BatchRename(pane.selected.toList()) },
                        onChecksum = {
                            pane.selected.singleOrNull()?.let { dialog = DialogKind.Checksum(File(it)) }
                        },
                        onBookmarks = { side -> sheet = SheetKind.Bookmarks(side) },
                        bookmarkSplit = prefs.bookmarkSwipeSplit,
                        onApkInfo = {
                            pane.selected.singleOrNull()?.let { sheet = SheetKind.Apk(File(it)) }
                        },
                        onChmod = {
                            pane.selected.singleOrNull()?.let {
                                dialog = DialogKind.Chmod(File(it), File(it).let { f -> runCatching { com.suibian.sunfile.data.Shell.modeOf(f.absolutePath) }.getOrNull() })
                            }
                        },
                        onQuickSelect = { index, pos -> vm.selectAt(pos, index) },
                        onDragSelect = { index, a, b, off -> vm.selectRange(a, b, index, off) },
                        onFilter = { dialog = DialogKind.Filter(pane.filter) },
                        onClearFilter = { vm.clearFilter() },
                        onGoto = { dialog = DialogKind.Goto(pane.path) },
                        onSelectSimilar = { vm.selectSimilar() },
                        onShareSelection = {
                            val targets = pane.selected.map { File(it) }
                            if (targets.isEmpty()) {
                                Toast.makeText(context, "先选中文件", Toast.LENGTH_SHORT).show()
                            } else if (targets.size == 1) {
                                if (!shareFile(context, targets.first())) {
                                    Toast.makeText(context, "分享失败", Toast.LENGTH_SHORT).show()
                                }
                            } else {
                                shareFiles(context, targets)
                            }
                        },
                        onCompareSelection = {
                            val targets = pane.selected.map { File(it) }
                            if (targets.size != 2) {
                                Toast.makeText(context, "请选中两个文件", Toast.LENGTH_SHORT).show()
                            } else {
                                showViewer(Viewer.Compare(targets[0], targets[1]))
                            }
                        }
                    )

                    Page.EditorPage -> {
                        val f = editorTarget
                        if (f == null) {
                            // 编辑器已关闭但页面还留着：只弹掉编辑页，保留底下的页面
                            LaunchedEffect(Unit) {
                                pageStack = pageStack.filterNot { it == Page.EditorPage }
                                    .ifEmpty { listOf(Page.Files) }
                            }
                        } else {
        // 编辑器
        editorTarget?.let { file ->
            EditorOverlay(
                file = file,
                origin = editorOrigin,
                initialLine = editorLine,
                vm = editorVm,
                prefs = prefs,
                onEditorPrefs = { size, wrap, lines, comp -> vm.setEditorPrefs(size, wrap, lines, comp) },
                onSmoothMode = { vm.setEditorSmoothMode(it) },
                onOpenHex = { f ->
    editorVm.reset()
    editorTarget = null
    // 👇 修复十六进制白屏/闪退：给 UI 切换留出帧时间
    scope.launch {
        delay(100)
        showViewer(Viewer.Hex(f))
    }
},
                // 历史版本 → 对比分析器（以当前文件为主窗口）
                onCompareRevision = { revision, current ->
                    editorVm.reset()
                    editorTarget = null
                    // 从编辑页切到对比查看器：替换栈顶，不先 goBack（否则会把上一页一起退掉）
                    viewer = Viewer.Compare(revision, current)
                },
                onClose = {
                    val pending = zipEdit
                    zipEdit = null
                    editorTarget = null
                    editorLine = 0
                    if (pending != null) {
                        scope.launch {
                            val now = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                runCatching { hashOf(pending.temp) }.getOrDefault("")
                            }
                            if (now != pending.hash) {
                                val bytes = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    runCatching { pending.temp.readBytes() }.getOrNull()
                                }
                                if (bytes != null) {
                                    val entryName = pending.entry
                                    // 写回后就地刷新压缩包那一栏，并重新高亮这个条目
                                    val write = {
                                        vm.zipPutEntry(pending.zip, entryName, bytes) { ok ->
                                            if (ok) {
                                                vm.refresh()
                                                vm.revealInArchive(
                                                    active,
                                                    ArchivePath.parentOf(entryName),
                                                    listOf(entryName.substringAfterLast('/'))
                                                )
                                            }
                                        }
                                    }
                                    // 设置里开启「自动写回」时不弹确认，直接更新压缩包。
                                    if (prefs.archiveAutoWrite) write() else archivePendingWrite = entryName to write
                                }
                            }
                        }
                    }
                    if (pending != null) archivePreviews.remove(pending.temp.absolutePath)
                    vm.refreshAll()
                    // 只弹出编辑器页面：底下的压缩包/预览还在查看器栈里，
                    // 返回后原地恢复，不会出现「先空白再重建」的闪动。
                    // 关掉编辑器只弹掉编辑页本身；下面若是文件列表就停在那里。
                    pageStack = pageStack.filterNot { it == Page.EditorPage }
                        .ifEmpty { listOf(Page.Files) }
                }
            )
        }

                        }
                    }

                    Page.ViewerPage -> {
                        // 查看器整体包一层：所有查看器都能透出底下的壁纸
                        Box(Modifier.fillMaxSize().pageBackground()) {
                            if (viewer == null) {
                                // 正在进编辑器 / 已经不在查看器页时什么都不做；
                                // 否则才处理「栈里还有一层就恢复，否则退出」。
                                LaunchedEffect(editorTarget, page, pageStack.size) {
                                    if (editorTarget != null) return@LaunchedEffect
                                    if (pageStack.lastOrNull() != Page.ViewerPage) return@LaunchedEffect
                                    val back = viewerStack.lastOrNull()
                                    if (back != null) {
                                        viewerStack = viewerStack.dropLast(1)
                                        viewer = back
                                    } else {
                                        pageStack = pageStack.dropLast(1).ifEmpty { listOf(Page.Files) }
                                    }
                                }
                            } else {
        // 查看器
        when (val v = viewer) {
            is Viewer.Hex -> HexEditorOverlay(v.file) { closeViewer() }
            is Viewer.Compare -> CompareOverlay(v.left, v.right) { closeViewer() }
            is Viewer.Storage -> StorageInsights(v.root) { closeViewer() }
            is Viewer.Sqlite -> SqliteInspectorScreen(v.file) { closeViewer() }
            is Viewer.ProjectReplace -> ProjectReplaceScreen(v.root) { closeViewer() }
            is Viewer.Git -> GitOverviewScreen(v.root) { closeViewer() }
            is Viewer.Reverse -> ReverseOverlay(
                file = v.file,
                startTab = v.tab,
                onEditResources = { source -> showViewer(Viewer.Arsc(source)) },
                onClose = { closeViewer() }
            )
            is Viewer.Arsc -> ArscOverlay(v.source) { closeViewer() }
            is Viewer.NinePatch -> NinePatchOverlay(v.file) { closeViewer() }
            is Viewer.AxmlEdit -> AxmlEditorOverlay(v.file, v.entry) { closeViewer() }
            is Viewer.Smali -> SmaliOverlay(
                apk = v.file,
                prefs = prefs,
                onEditorPrefs = { size, wrap, lines, comp -> vm.setEditorPrefs(size, wrap, lines, comp) },
                onClose = { closeViewer() }
            )
is Viewer.Web -> WebPreviewOverlay(
    file = v.file,
    onClose = { closeViewer() },
    onEdit = {
        // 预览转编辑：清掉查看器，只留编辑器；页面切换交给 LaunchedEffect 统一处理，
        // 这里不自己 backToFiles，避免把即将进入的编辑页也一起从栈里弹掉。
        viewer = null
        viewerStack = emptyList()
        editorOrigin = Offset.Zero
        editorTarget = v.file
    }
)
            is Viewer.Xml -> XmlScreen(
                file = v.file,
                onClose = { closeViewer() },
                onEditText = { f ->
                    viewer = null
                    viewerStack = emptyList()
                    editorOrigin = Offset.Zero
                    editorTarget = f
                },
                // 二进制 XML 交给清单编辑器，不能当文本打开
                onEditBinary = { f -> showViewer(Viewer.AxmlEdit(f)) }
            )
            is Viewer.FontFile -> FontScreen(v.file) { closeViewer() }
            is Viewer.Apks -> ApksScreen(
                file = v.file,
                onClose = { closeViewer() },
                onOpenZip = { f -> openArchiveInPane(f) }
            )
            is Viewer.ClassFile -> ClassScreen(v.file) { closeViewer() }
            is Viewer.Script -> ScriptScreen(v.file) { closeViewer() }
            is Viewer.PluginFile -> PluginInfoScreen(v.file) { closeViewer() }
            is Viewer.ComparePick -> ComparePickerScreen(
                source = v.source,
                onClose = { closeViewer() },
                onPick = { other -> showViewer(Viewer.Compare(v.source, other)) }
            )
            is Viewer.Image -> ImageViewerOverlay(v.file, v.playlist) { closeViewer() }
            is Viewer.Audio -> AudioSheetOverlay(v.file, v.playlist) { closeViewer() }
            is Viewer.Video -> VideoViewerOverlay(v.file, v.playlist) { closeViewer() }
            is Viewer.Pdf -> PdfViewerOverlay(v.file) { closeViewer() }
            is Viewer.Doc -> DocumentViewerOverlay(
                file = v.file,
                onClose = { closeViewer() },
                onOpenExternal = { f ->
                    closeViewer()
                    if (!openExternally(context, f)) openWithTarget = f
                }
            )
            null -> Unit
        }

                            }
                        }
                    }

                    Page.Search -> Unit

                    Page.Terminal -> TerminalPage(
                        onBack = { goBack() },
                        onOpenPath = { path ->
                            // 终端里 cd 出来的路径可能还是压缩包内路径：交给 load 统一处理
                            vm.navigate(path)
                            go(Page.Files)
                        }
                    )

                    Page.Changelog -> ChangelogPage(onBack = { goBack() })

                    Page.Thanks -> ThanksPage(onBack = { goBack() })

                    Page.Saf -> SafPage(
                        path = safPath,
                        label = safLabel,
                        treeUri = safTree,
                        onBack = { goBack() },
                        onOpen = { f -> openFromList(f, Offset.Zero) },
                        onExport = { node ->
                            val dest = panes[active].currentDir
                            scope.launch {
                                val out = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    com.suibian.sunfile.data.SafRepo.copyTo(context, node, dest)
                                }
                                Toast.makeText(
                                    context,
                                    if (out != null) "已导出到 ${dest.name}" else "导出失败",
                                    Toast.LENGTH_SHORT
                                ).show()
                                vm.refreshAll()
                            }
                        }
                    )

                    Page.SysInfo -> SystemInfoPage(onBack = { goBack() })

                    Page.Xiaoji -> XiaojiAiPage(
                        onBack = { goBack(); xiaojiInitialText = "" },
                        initialText = xiaojiInitialText,
                        requestKey = xiaojiRequest,
                        onInitialTextConsumed = { xiaojiInitialText = "" },
                        onSendToEditor = { text ->
                            val tmp = File(context.cacheDir, "小记-${System.currentTimeMillis()}.md")
                            if (runCatching { tmp.writeText(text) }.isSuccess) {
                                editorOrigin = Offset.Zero
                                editorTarget = tmp
                            } else {
                                Toast.makeText(context, "无法创建临时文件", Toast.LENGTH_SHORT).show()
                            }
                        }
                    )

                    Page.Plugins -> PluginPage(onBack = { goBack() }, onMtPlugins = { go(Page.MtPlugins) })

                    Page.Mcp -> McpPage(onBack = { goBack() })

                    Page.Inspect -> InspectPage(onBack = { goBack() })

                    Page.MtPlugins -> MtPluginPage(onBack = { goBack() })


                    Page.Apps -> AppsPage(onBack = { goBack() })

                    Page.Remote -> RemotePage(onBack = { goBack() }, defaultRoot = pane.path)

                    Page.Network -> {
                        val nm = networkMount
                        if (nm == null) {
                            // 不在组合期间改导航状态：放到下一帧再退回去
                            LaunchedEffect(Unit) { go(Page.Files) }
                        } else {
                            RemoteBrowserPage(
                                mount = nm,
                                onBack = { goBack() },
                                onOpenLocalPath = { p -> vm.navigate(p); go(Page.Files) },
                                // 下载到缓存后直接进内置查看器/编辑器，而不是甩给系统
                                onPreview = { f -> openFromList(f, Offset.Zero) }
                            )
                        }
                    }

                    Page.Signing -> SigningPage(onBack = { goBack() })

                    Page.SmaliRef -> SmaliRefPage(onBack = { goBack() })

                    Page.Passwords -> PasswordPage(onBack = { goBack() })

                    Page.Stream -> StreamPage(onBack = { goBack() })

                    Page.Payload -> PayloadPage(onBack = { goBack() })

                    Page.ColorPick -> ColorPickerPage(onBack = { goBack() })

                    Page.Music -> MusicPage(onBack = { goBack() })

                    Page.Trash -> {
                        val items = remember(trashTick) { vm.trashItems() }
                        TrashPage(
                            items = items,
                            onBack = { goBack() },
                            onRestore = { item -> vm.restoreTrash(item) { trashTick++ } },
                            onPurge = { item -> vm.purgeTrash(item) { trashTick++ } },
                            onEmpty = { vm.emptyTrash { trashTick++ } }
                        )
                    }
                    Page.Settings -> SettingsPage(
                        prefs = prefs,
                        apply = { block -> vm.updatePrefs(block) },
                        onBack = { goBack() },
                        onRequestRoot = {
                            scope.launch {
                                val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    com.suibian.sunfile.data.Shell.requestSu()
                                }
                                Toast.makeText(
                                    context,
                                    if (ok) "已获得 Root" else "未获得 Root",
                                    Toast.LENGTH_SHORT
                                ).show()
                                vm.refreshAll()
                            }
                        },
                        onRequestShizuku = {
                            when {
                                !com.suibian.sunfile.data.ShizukuBridge.installed(context) ->
                                    Toast.makeText(context, "请先安装 Shizuku", Toast.LENGTH_SHORT).show()
                                !com.suibian.sunfile.data.ShizukuBridge.running() ->
                                    Toast.makeText(context, "请先在 Shizuku 里启动服务", Toast.LENGTH_SHORT).show()
                                !com.suibian.sunfile.data.ShizukuBridge.permitted() ->
                                    com.suibian.sunfile.data.ShizukuBridge.requestPermission()
                                else -> scope.launch {
                                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                        com.suibian.sunfile.data.Shell.requestShizuku()
                                    }
                                    vm.refreshAll()
                                }
                            }
                        },
                        onInstallShizuku = {
                            val pkg = com.suibian.sunfile.data.ShizukuBridge.PACKAGE
                            val launched = runCatching {
                                val i = context.packageManager.getLaunchIntentForPackage(pkg)
                                if (i != null) {
                                    context.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                    true
                                } else false
                            }.getOrDefault(false)
                            if (!launched) {
                                runCatching {
                                    context.startActivity(
                                        Intent(
                                            Intent.ACTION_VIEW,
                                            Uri.parse("https://github.com/RikkaApps/Shizuku/releases")
                                        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    )
                                }
                            }
                        },
                        onCheckUpdate = { updateVm.check(silent = false, useAccelerator = prefs.useAccelerator) },
                        onChangelog = { go(Page.Changelog) },
                        onAbout = { dialog = DialogKind.About },
                        onSupportDeveloper = { dialog = DialogKind.SupportDeveloper },
                        onOpenSource = {
                            runCatching {
                                context.startActivity(
                                    Intent(
                                        Intent.ACTION_VIEW,
                                        Uri.parse("https://mha.ct.ws/")
                                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }
                        },
                        onThanks = { go(Page.Thanks) },
                        onAppInfo = {
                            runCatching {
                                context.startActivity(
                                    Intent(
                                        android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.parse("package:${context.packageName}")
                                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }
                        },
                        onTrash = { go(Page.Trash) },
                        dataDir = remember {
                            runCatching { com.suibian.sunfile.data.Mt2.root(context).absolutePath }
                                .getOrDefault("")
                        }
                    )
                    // 👇 直接在这里加上咱们的页面（注意缩进对齐）
Page.GodHand -> GodHandScreen(
    onBack = { goBack() },
    onOpenFolder = { path ->
        vm.navigate(path) // 让底层的文件管理器跳转过去
        go(Page.Files)    // 退出上帝之手，切回文件列表
    }
)
                }
            }

            busy?.let { op ->
                BusyBar(
                    op = op,
                    onCancel = if (op.canCancel) ({ vm.cancelBusy() }) else null,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 72.dp)
                )
            }

            // 加密压缩包：口令只留在本次运行的内存里，不写盘
            zipPasswordRequest?.let { zip ->
                InputDialog(
                    title = "输入密码",
                    label = "${zip.name} 的口令",
                    initial = "",
                    confirmText = "打开",
                    onDismiss = { zipPasswordRequest = null; zipPasswordPromptOrigin = null },
                    onConfirm = { pw ->
                        // 不要 trim：密码首尾空格也是密码的一部分
                        val pass = pw
                        if (pass.isEmpty()) {
                            Toast.makeText(context, "请输入密码", Toast.LENGTH_SHORT).show()
                        } else {
                            zipPasswordRequest = null
                            // 按格式校验：zip 用 zip4j，7z / rar 真正解第一个文件
                            val ok = com.suibian.sunfile.data.Archives.verifyPassword(zip, pass)
                            if (!ok) {
                                Toast.makeText(context, "密码不正确", Toast.LENGTH_SHORT).show()
                            } else {
                                vm.setArchivePassword(zip, pass, refresh = false)
                                val pending = zipPasswordPromptOrigin
                                zipPasswordPromptOrigin = null
                                if (pending != null) {
                                    // 先完成用户本来要做的事：重新预览那个条目
                                    val target = pane.entries.firstOrNull { it.path == pending }
                                    if (target != null) {
                                        openArchiveEntry(target, Offset.Zero)
                                    } else {
                                        openArchiveInPane(zip)
                                    }
                                } else {
                                    openArchiveInPane(zip)
                                }
                            }
                        }
                    }
                )
            }

            // 压缩包任务：进度 + 逐条日志。进行中不可关，结束后可以关掉看结果。
            archiveJob?.let { job ->
                SunDialog(onDismiss = { if (!job.running) vm.dismissArchiveJob() }) {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Text(
                            job.title,
                            color = SunColors.TextPrimary,
                            fontSize = 16.sp,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.Medium
                        )
                        job.destDir?.let {
                            Text(
                                it.absolutePath,
                                color = SunColors.TextTertiary,
                                fontSize = 10.sp,
                                maxLines = 2,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 2.dp)
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        ArchiveLogPanel(
                            title = if (job.running) "正在处理…" else "处理结果",
                            lines = job.lines,
                            running = job.running,
                            progress = busy?.progress ?: 0f,
                            current = busy?.currentFile.orEmpty(),
                            ok = job.ok,
                            maxHeight = 240.dp
                        )
                        Row(
                            Modifier.fillMaxWidth().padding(top = 12.dp),
                            horizontalArrangement = Arrangement.End
                        ) {
                            if (job.running) {
                                androidx.compose.material3.TextButton(onClick = { vm.cancelBusy() }) {
                                    Text("取消", color = SunColors.Danger, fontSize = 13.sp)
                                }
                            } else {
                                androidx.compose.material3.TextButton(onClick = { vm.dismissArchiveJob() }) {
                                    Text("完成", color = SunColors.Accent, fontSize = 13.sp)
                                }
                            }
                        }
                    }
                }
            }

            // 包内文件修改后统一确认是否写回压缩包
            archivePendingWrite?.let { (entryName, write) ->
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { archivePendingWrite = null },
                    containerColor = SunColors.Surface4,
                    shape = SunShapes.Dialog,
                    title = { Text("提示", color = SunColors.TextPrimary, fontSize = 15.sp) },
                    text = {
                        Text(
                            "文件\"$entryName\"已被修改，你希望在压缩文件中更新它吗？",
                            color = SunColors.TextSecondary, fontSize = 11.5.sp, lineHeight = 17.sp
                        )
                    },
                    confirmButton = {
                        androidx.compose.material3.TextButton(onClick = {
                            val action = write
                            archivePendingWrite = null
                            action()
                        }) { Text("确定", color = SunColors.Accent, fontSize = 13.sp) }
                    },
                    dismissButton = {
                        androidx.compose.material3.TextButton(onClick = { archivePendingWrite = null }) {
                            Text("取消", color = SunColors.TextSecondary, fontSize = 13.sp)
                        }
                    }
                )
            }

            SnackbarHost(
                hostState = snackbarHost,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 74.dp, start = 12.dp, end = 12.dp)
            )
        }
    }

    // ---------------- 长按菜单 ----------------

    contextMenu?.let { (entry, anchorPos) ->
        val target = entry.file
        // 这一栏在压缩包里，还是本地目录？两种情况菜单项一样、可用性不同。
        val paneArchive = pane.archive
        // 这一栏处于压缩包中就是包内条目（路径是「包文件/包内路径」的真实路径）
        val isInZip = paneArchive != null
        val entryArchive = paneArchive?.file
        val entryName = entryArchive?.let { ArchivePath.insideOf(it, entry.path) }?.ifEmpty { null }
        val zipMeta = entryArchive?.let { z ->
            runCatching { com.suibian.sunfile.data.ZipArchive.meta(z) }.getOrNull()
        }
        // 只有未加密、未损坏的 ZIP 才能改名/删除条目
        val entryWritable = entryArchive == null || zipMeta?.writable == true
        // 对面那一栏如果也在压缩包里，就没有「本地目录」可以解压/复制过去
        val other = panes[1 - active]
        val otherArchive = other.archive
        val otherRealDir: File? = otherArchive?.let { it.file.parentFile } ?: other.currentDir
        // 「解压到当前目录」= 这个压缩包所在的本地目录；本地栏里就是当前目录本身
        val currentRealDir: File = paneArchive?.file?.parentFile ?: pane.currentDir
        val isApk = target.extension.equals("apk", true)
        /*
         * 多选 -> 批量。
         *
         * 以前长按任何一个文件，菜单永远只作用于「手指下面那一个」，用户选了一屏
         * 文件再长按，删的压的还是只有一个。这里统一成：选择模式且已选多项时，
         * 菜单对象是**全部所选**；单项功能（打开、重命名、属性…）自动收起。
         */
        val selectedEntries = remember(entry.path, pane.selectionMode, pane.selected.size, panes) {
            if (pane.selectionMode && pane.selected.isNotEmpty()) {
                panes[active].entries.filter { pane.selected.contains(it.path) }
                    .ifEmpty { listOf(entry) }
            } else {
                listOf(entry)
            }
        }
        val multi = selectedEntries.size > 1
        val paths = selectedEntries.map { it.path }
        val selectedFiles = selectedEntries.map { it.file }
        // 目标压缩包：对面栏正停在包里时，那个包就是添加目标；
        // 反过来，本栏在包里、对面是本地目录时，也可以用正常复制把条目送出去。
        val targetZip = otherArchive?.file
        // 解压前先过一遍确认框：同名冲突怎么处理、解到哪一栏，那里一次选完。
        fun startExtract(archive: File, names: List<String>?, dir: File) {
            extractPolicy = prefs.archiveConflict
            dialog = DialogKind.Extract(
                archive = archive,
                names = names,
                currentDir = dir,
                otherDir = otherRealDir ?: dir
            )
        }
        val pluginActions = remember(entry.path, selectedFiles) {
            runCatching { com.suibian.sunfile.data.PluginHub.actionsFor(context, selectedFiles) }.getOrDefault(emptyList())
        }
        EntryActionMenu(
            entry = entry,
            anchor = anchorPos,
            stack = if (selectedEntries.size > 1) selectedEntries else emptyList(),
            onDismiss = { contextMenu = null },
            actions = buildList {
                // ---- 打开 ----
                if (!multi) {
                    add(
                        EntryAction(
                            icon = if (entry.isDir) Icons.Outlined.FolderOpen else Icons.Outlined.OpenInNew,
                            label = when {
                                entry.isDir -> "进入文件夹"
                                isInZip -> "打开预览"
                                else -> "打开"
                            }
                        ) {
                            if (isInZip) {
                                if (entry.isDir) vm.open(active, entry.path) else openArchiveEntry(entry, anchorPos)
                            } else if (entry.isDir) {
                                vm.open(active, entry.path)
                            } else if (FileKinds.isZipReadable(target)) {
                                openArchiveInPane(target)
                            } else {
                                openFromList(target, anchorPos)
                            }
                        }
                    )
                    if (!entry.isDir && !isInZip) {
                        add(EntryAction(Icons.Outlined.OpenInNew, "打开方式…") { openWithTarget = target })
                    }
                }

                // ---- 两栏之间搬运 ----
                // 对面在压缩包里 →「添加到压缩包」；否则才是普通复制/移动
                // 本栏在压缩包里时不能往别的包添加（先解压出来），这一项直接不显示
                if (targetZip != null && !isInZip) {
                    add(
                        EntryAction(
                            icon = Icons.Outlined.Archive,
                            label = if (multi) "添加 ${paths.size} 项" else "添加"
                        ) {
                            val sources = paths
                            dialog = DialogKind.AddToArchive(
                                zip = targetZip,
                                pane = 1 - active,
                                archivePath = panes[1 - active].path,
                                sources = sources
                            )
                        }
                    )
                } else {
                    add(
                        EntryAction(
                            icon = Icons.Outlined.ContentCopy,
                            label = if (multi) "复制 ${paths.size} 项到另一栏" else "复制到另一栏",
                        ) {
                            vm.copyToOtherPane(paths)
                        }
                    )
                    // 压缩包里不能移动（只能解压出来），直接不显示
                    if (!isInZip) {
                        add(
                            EntryAction(
                                icon = Icons.Outlined.ContentCut,
                                label = if (multi) "移动 ${paths.size} 项到另一栏" else "移动到另一栏"
                            ) {
                                vm.moveToOtherPane(paths)
                            }
                        )
                    }
                }

                // ---- 剪贴板 ----
                add(EntryAction(Icons.Outlined.ContentCopy, if (multi) "复制这 ${paths.size} 项" else "复制") {
                    if (!multi) vm.selectOnly(entry)
                    vm.setClipboard(false)
                })
                if (!isInZip) {
                    add(
                        EntryAction(
                            icon = Icons.Outlined.ContentCut,
                            label = if (multi) "剪切这 ${paths.size} 项" else "剪切"
                        ) {
                            if (!multi) vm.selectOnly(entry)
                            vm.setClipboard(true)
                        }
                    )
                }

                // ---- 重命名：加密/只读的包里的条目不能改 ----
                if (!multi) {
                    add(
                        EntryAction(
                            icon = Icons.Outlined.DriveFileRenameOutline,
                            label = "重命名",
                            enabled = entryWritable,
                            hint = if (!entryWritable) zipMeta?.blockedReason else null
                        ) {
                            if (isInZip) {
                                if (entryName != null) dialog = DialogKind.ZipRename(entryArchive!!, entryName)
                            } else {
                                dialog = DialogKind.Rename(target)
                            }
                        }
                    )
                }

                if (!multi && !isInZip && entry.isDir && target.isDirectory) {
                    add(EntryAction(icon = Icons.Outlined.Info, label = "Git引用") {
                        showViewer(Viewer.Git(target))
                    })
                    add(EntryAction(icon = Icons.Outlined.Search, label = "工程替换") {
                        showViewer(Viewer.ProjectReplace(target))
                    })
                    add(EntryAction(icon = Icons.Outlined.Info, label = "空间分析") {
                        showViewer(Viewer.Storage(target))
                    })
                }

                // ---- 打包：压缩包里不能再打包、也不能再加密，直接不显示 ----
                if (!isInZip) {
                    add(
                        EntryAction(
                            icon = Icons.Outlined.Archive,
                            label = if (multi) "压缩为 ZIP（${paths.size} 项）" else "压缩为 ZIP"
                        ) {
                            dialog = DialogKind.Compress(paths)
                        }
                    )
                    add(
                        EntryAction(
                            icon = Icons.Outlined.Lock,
                            label = if (multi) "加密这 ${paths.size} 项…" else "文件加密…"
                        ) {
                            pqSealTarget = paths
                        }
                    )
                }

                // ---- 选中项是压缩包本身：随时整包解压 ----
                if (!multi && !entry.isDir && !isInZip && FileKinds.isZipReadable(target)) {
                    add(
                        EntryAction(
                            icon = Icons.Outlined.Unarchive,
                            label = "解压…",
                        ) {
                            startExtract(target, null, currentRealDir)
                        }
                    )
                }
                // 包内条目也要能解压：多选时解选中的全部
                if (isInZip && entryArchive != null) {
                    val zipForExtract = entryArchive
                    val names = selectedEntries.mapNotNull {
                        ArchivePath.insideOf(zipForExtract, it.path)?.ifEmpty { null }
                    }
                    if (names.isNotEmpty()) {
                        add(
                            EntryAction(
                                icon = Icons.Outlined.Unarchive,
                                label = if (names.size > 1) "解压这 ${names.size} 项…" else "解压…"
                            ) {
                                startExtract(zipForExtract, names, currentRealDir)
                            }
                        )
                    }
                }

                if (!multi && isApk && !isInZip) {
                    add(EntryAction(Icons.Outlined.Android, "安装") {
                        sheet = null
                        if (prefs.confirmInstall) {
                            installTarget = target
                        } else {
                            installBusy = true
                            scope.launch { runInstall(context, target, prefs, installProgress) { installBusy = false } }
                        }
                    })
                    add(EntryAction(Icons.Outlined.Info, "安装包信息") {
                        showViewer(Viewer.Reverse(target, 0))
                    })
                    add(EntryAction(Icons.Outlined.Description, "反编译 AndroidManifest") {
                        showViewer(Viewer.Reverse(target, 1))
                    })
                    add(EntryAction(Icons.Outlined.Terminal, "Dex 结构浏览") {
                        showViewer(Viewer.Reverse(target, 2))
                    })
                }
                if (!multi && !entry.isDir && !isInZip) {
                    add(EntryAction(Icons.Outlined.Description, "用文本打开") {
                        openWith(target, OpenMode.TEXT)
                    })
                }
                if (!isInZip) {
                    add(EntryAction(Icons.Outlined.Share, if (multi) "分享这 ${paths.size} 项" else "分享") {
                        val ok = if (selectedFiles.size > 1) shareFiles(context, selectedFiles)
                        else shareFile(context, selectedFiles.first())
                        if (!ok) Toast.makeText(context, "分享失败", Toast.LENGTH_SHORT).show()
                    })
                }
                if (!multi) {
                    add(EntryAction(Icons.Outlined.Info, "属性") {
                        dialog = DialogKind.Properties(target)
                    })
                    add(EntryAction(Icons.Outlined.SelectAll, "多选") { vm.selectOnly(entry) })
                    add(
                        EntryAction(
                            Icons.Outlined.BookmarkBorder,
                            if (prefs.bookmarks.contains(currentRealDir.absolutePath)) "取消收藏" else "收藏当前目录"
                        ) {
                            vm.toggleBookmark(currentRealDir.absolutePath)
                        }
                    )
                }
                add(EntryAction(Icons.Outlined.ContentCopy, if (multi) "复制 ${paths.size} 条路径" else "复制路径") {
                    copyPath(paths.joinToString("\n"))
                })
                if (!isInZip) {
                    add(
                        EntryAction(
                            icon = Icons.Outlined.DriveFileRenameOutline,
                            label = "批量重命名"
                        ) {
                            dialog = DialogKind.BatchRename(paths)
                        }
                    )
                }
                pluginActions.forEach { act ->
                    add(
                        EntryAction(
                            Icons.Outlined.Code,
                            act.label,
                            act.pluginName
                        ) {
                            scope.launch {
                                val out = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    runCatching {
                                        com.suibian.sunfile.data.PluginHub.run(
                                            context,
                                            act,
                                            selectedFiles,
                                            com.suibian.sunfile.data.Shell.rootAvailable
                                        )
                                    }.getOrElse { e -> "执行失败：${e.message}" }
                                }
                                pluginOutput = out?.ifBlank { "没有输出" } ?: "没有输出"
                            }
                        }
                    )
                }
                add(
                    EntryAction(
                        icon = Icons.Outlined.Delete,
                        label = if (multi) "删除这 ${paths.size} 项" else "删除",
                        danger = true,
                        enabled = entryWritable,
                        hint = if (!entryWritable) zipMeta?.blockedReason else null
                    ) {
                        if (isInZip) {
                            // 包内条目的真实路径减去包文件路径 = 包内相对路径
                            val names = entryArchive?.let { zip ->
                                selectedEntries.mapNotNull { ArchivePath.insideOf(zip, it.path)?.ifEmpty { null } }
                            }.orEmpty()
                            if (entryArchive != null && names.isNotEmpty()) {
                                dialog = DialogKind.ArchiveDelete(entryArchive, names, active)
                            }
                        } else {
                            dialog = DialogKind.Delete(paths)
                        }
                    }
                )
            }
        )
    }

    // ---------------- 底部面板 ----------------

    when (val s = sheet) {
        is SheetKind.New -> {
    sheet = null
    dialog = DialogKind.NewFile // 直接触发咱们的合体弹窗
}

        is SheetKind.Sort -> SortSheet(
            current = prefs.sort.mode,
            ascending = prefs.sort.ascending,
            onPick = { mode -> sheet = null; vm.setSort(mode) },
            onDismiss = { sheet = null }
        )

        is SheetKind.Entry -> EntrySheet(
            entry = s.entry,
            bookmarked = prefs.bookmarks.contains(if (s.entry.isDir) s.entry.path else (s.entry.file.parent ?: s.entry.path)),
            onDismiss = { sheet = null },
            onOpen = {
                sheet = null
                if (s.entry.isDir) vm.navigate(s.entry.path) else openFromList(s.entry.file, Offset.Zero)
            },
            onOpenWith = {
                sheet = null
                openWithTarget = s.entry.file
            },
            onRename = { sheet = null; dialog = DialogKind.Rename(s.entry.file) },
            onProperties = { sheet = null; dialog = DialogKind.Properties(s.entry.file) },
            onCopyPath = {
                copyPath(s.entry.path)
                sheet = null
            },
            onShare = {
                sheet = null
                if (!shareFile(context, s.entry.file)) {
                    Toast.makeText(context, "分享失败", Toast.LENGTH_SHORT).show()
                }
            },
            onCompress = { sheet = null; dialog = DialogKind.Compress(listOf(s.entry.path)) },
            onBookmark = {
                vm.toggleBookmark(if (s.entry.isDir) s.entry.path else (s.entry.file.parent ?: s.entry.path))
                sheet = null
            },
            onDelete = { sheet = null; dialog = DialogKind.Delete(listOf(s.entry.path)) },
            onInstall = {
                sheet = null
                if (prefs.confirmInstall) {
                    installTarget = s.entry.file
                } else {
                    installBusy = true
                    scope.launch { runInstall(context, s.entry.file, prefs, installProgress) { installBusy = false } }
                }
            },
            onOpenAsText = { sheet = null; openWith(s.entry.file, OpenMode.TEXT) }
        )

        // 跳转面板里的当前地址就是这一栏的真实路径（包内目录即 …/xxx.zip/assets）
        is SheetKind.Path -> PathSheet(
            current = pane.path,
            bookmarks = prefs.bookmarks,
            onDismiss = { sheet = null },
            onGo = { path -> sheet = null; vm.navigate(path) }
        )

        is SheetKind.Bookmarks -> BookmarkSheet(
            bookmarks = prefs.bookmarks,
            current = panes.getOrNull(s.side)?.path ?: pane.path,
            onDismiss = { sheet = null },
            onGo = { path ->
                sheet = null
                val side = s.side.coerceIn(0, 1)
                vm.open(side, path)
                vm.setActive(side)
            },
            onRemove = { path -> vm.prefsStore.removeBookmark(path) }
        )

        is SheetKind.Apk -> ApkSheet(file = s.file, onDismiss = { sheet = null })

        is SheetKind.OpenWith -> OpenWithSheet(
            file = s.file,
            remembered = prefs.openWith[FileKinds.extensionOf(s.file)],
            onDismiss = { sheet = null },
            onPick = { mode ->
                sheet = null
                openWith(s.file, mode)
            },
            onPickAndRemember = { mode ->
                vm.setOpenWith(FileKinds.extensionOf(s.file), mode)
                sheet = null
                openWith(s.file, mode)
            },
            onSetDefault = { mode ->
                vm.setOpenWith(FileKinds.extensionOf(s.file), mode)
                sheet = null
                Toast.makeText(context, "已设为默认：${mode.label}", Toast.LENGTH_SHORT).show()
            },
            onManage = { sheet = SheetKind.OpenWithManager }
        )

        is SheetKind.OpenWithManager -> OpenWithManagerSheet(
            mapping = prefs.openWith,
            onRemove = { ext -> vm.setOpenWith(ext, null) },
            onClearAll = { vm.clearAllOpenWith(); sheet = null },
            onDismiss = { sheet = null }
        )

        null -> Unit
    }

    // 未知类型默认弹出打开方式
    openWithTarget?.let { file ->
        OpenWithSheet(
            file = file,
            remembered = prefs.openWith[FileKinds.extensionOf(file)],
            onDismiss = { openWithTarget = null },
            onPick = { mode ->
                openWithTarget = null
                openWith(file, mode)
            },
            onPickAndRemember = { mode ->
                vm.setOpenWith(FileKinds.extensionOf(file), mode)
                openWithTarget = null
                openWith(file, mode)
            },
            onSetDefault = { mode ->
                vm.setOpenWith(FileKinds.extensionOf(file), mode)
                openWithTarget = null
                Toast.makeText(context, "已设为默认：${mode.label}", Toast.LENGTH_SHORT).show()
            },
            onManage = {
                openWithTarget = null
                sheet = SheetKind.OpenWithManager
            }
        )
    }

    // ---------------- 对话框 ----------------

    externalPick?.let { f ->
        ExternalAppSheet(file = f, onDismiss = { externalPick = null })
    }

    signingImport?.let { f ->
        SignImportDialog(
            file = f,
            onDismiss = { signingImport = null },
            onDone = { signingImport = null; vm.refreshAll() }
        )
    }

    if (networkToolsOpen) {
        val store by StorageBook.config.collectAsStateWithLifecycle()
        NetworkToolsDialog(
            networks = store.networks,
            onOpenTool = { tool ->
                networkToolsOpen = false
                scope.launch { drawerState.close() }
                go(toolPage(tool))
            },
            onOpenNetwork = { net ->
                networkToolsOpen = false
                scope.launch { drawerState.close() }
                vm.navigate(net.uri)
                go(Page.Files)
            },
            onAddNetwork = {
                networkToolsOpen = false
                storeDialog = StorageDialog.AddNetwork
            },
            onDismiss = { networkToolsOpen = false }
        )
    }

    when (val d = dialog) {
        is DialogKind.Rename -> InputDialog(
            title = "重命名",
            label = "名称",
            initial = d.file.name,
            confirmText = "保存",
            onDismiss = { dialog = null },
            onConfirm = { name ->
    dialog = null
    vm.rename(d.file.absolutePath, name)
    // 记录新路径，触发定位高亮（包内条目交给 VM 重新读目录后自己定位）
    // 目录里的文件改名后定位到新名字（包内条目由 VM 重新读目录后自己定位）
    WangJiScrollTarget.to(java.io.File(d.file.parent, name).absolutePath)
}
)
// 👇 合并成这一个分支，不管建啥都弹这个窗口，里面的按钮自己决定建什么
DialogKind.NewFolder, DialogKind.NewFile -> WangJiCreateDialog(
    onDismiss = { dialog = null },
    onCreateFile = { name ->
        dialog = null
        vm.createInPane(false, name) { created ->
            // 本地新建成功返回 null（定位与选中已由 VM 处理）；压缩包内新建返回条目路径
            if (created != null) {
                WangJiScrollTarget.to(created)
                val entry = pane.entries.find { it.path == created }
                if (entry != null) {
                    vm.selectOnly(entry)
                    vm.setActive(active)
                }
            } else if (pane.archive == null) {
                // 本地新建：走原来的逻辑，文本文件顺手打开编辑器
                val file = File(pane.currentDir, name)
                if (FileRepo.looksLikeText(file)) {
                    editorOrigin = Offset.Zero
                    editorTarget = file
                }
            }
        }
    },
    onCreateFolder = { name ->
        dialog = null
        vm.createInPane(true, name) { created ->
            if (created != null) {
                WangJiScrollTarget.to(created)
                val entry = pane.entries.find { it.path == created }
                if (entry != null) {
                    vm.selectOnly(entry)
                    vm.setActive(active)
                }
            }
        }
    }
)
// 👇 把你刚才丢掉的那个 Delete 分支补回来了！
is DialogKind.Delete -> DeleteDialog(
    count = d.paths.size,
    names = d.paths.take(4).joinToString("\n") { File(it).name } +
        if (d.paths.size > 4) "\n…" else "",
    onDismiss = { dialog = null },
    onConfirm = { toTrash ->
        dialog = null
        vm.deletePaths(d.paths, trash = toTrash)
    }
)

        is DialogKind.ArchiveDelete -> DeleteDialog(
            count = d.entries.size,
            names = d.entries.take(4).joinToString("\n") { it.substringAfterLast('/') } + if (d.entries.size > 4) "\n…" else "",
            onDismiss = { dialog = null },
            onConfirm = { _ ->
                dialog = null
                vm.deleteArchiveEntries(d.zip, d.entries, d.pane)
            }
        )

        is DialogKind.Extract -> ExtractDialog(
            archivePath = d.archive.absolutePath,
            defaultDir = d.currentDir.absolutePath,
            otherDir = d.otherDir.absolutePath,
            otherInArchive = panes[1 - active].archive != null,
            policy = extractPolicy,
            onPolicyChange = { extractPolicy = it },
            onDismiss = { dialog = null },
            onExtract = { dest ->
                dialog = null
                vm.extractTo(active, d.archive, File(dest), extractPolicy, d.names)
            }
        )

        is DialogKind.AddToArchive -> AddToArchiveDialog(
            archivePath = d.archivePath,
            level = addLevel,
            mode = addMode,
            onLevel = { addLevel = it },
            onMode = { addMode = it },
            confirmText = "确定",
            onDismiss = { dialog = null },
            onConfirm = { path ->
                dialog = null
                vm.addToArchive(d.pane, d.zip, d.sources, path, addLevel, addMode)
            }
        )

        is DialogKind.Properties -> PropertiesDialog(
            file = d.file,
            loader = { vm.propertiesOf(it) },
            onDismiss = { dialog = null }
        )

        is DialogKind.Compress -> CompressDialog(
            paths = d.paths,
            onConfirm = { name, format, level, password ->
                dialog = null
                vm.compressAs(d.paths, name, format, level, password)
            },
            onDismiss = { dialog = null }
        )

        is DialogKind.BatchRename -> BatchRenameDialog(
            paths = d.paths,
            onConfirm = { expr ->
                dialog = null
                vm.renameWithExpr(d.paths, expr)
            },
            onDismiss = { dialog = null }
        )

        is DialogKind.ZipRename -> InputDialog(
            title = "重命名压缩包条目",
            label = "完整路径（改父目录即移动）",
            initial = d.entry,
            confirmText = "保存",
            onDismiss = { dialog = null },
            onConfirm = { name ->
                dialog = null
                val target = name.trim()
                if (target.isNotEmpty() && target != d.entry) {
                    vm.zipRenameEntry(d.zip, d.entry, target) { ok -> if (ok) vm.refresh() }
                }
            }
        )

        is DialogKind.Filter -> InputDialog(
            title = "过滤当前列表",
            label = "关键字 / 正则 / !否定",
            initial = d.current,
            confirmText = "应用",
            onDismiss = { dialog = null },
            onConfirm = { text ->
                dialog = null
                vm.setFilter(text)
            }
        )

        is DialogKind.Goto -> InputDialog(
            title = "跳转到路径",
            label = "绝对路径",
            initial = d.current,
            confirmText = "跳转",
            onDismiss = { dialog = null },
            onConfirm = { text ->
                dialog = null
                if (text.isNotBlank()) vm.navigate(text.trim())
            }
        )

        is DialogKind.Chmod -> ChmodDialog(
            file = d.file,
            current = d.current,
            onConfirm = { mode ->
                dialog = null
                vm.chmod(d.file.absolutePath, mode)
            },
            onDismiss = { dialog = null }
        )

        is DialogKind.Checksum -> ChecksumDialog(
            file = d.file,
            loader = { f, algo -> vm.checksumOf(f, algo) },
            onDismiss = { dialog = null }
        )

        DialogKind.About -> AboutDialog(
            version = BuildConfig.VERSION_NAME,
            onDismiss = { dialog = null },
            onCheckUpdate = {
                dialog = null
                updateVm.check(silent = false, useAccelerator = prefs.useAccelerator)
            }
        )

        DialogKind.SupportDeveloper -> SupportDeveloperSheet(onDismiss = { dialog = null })

        null -> Unit
    }

    pqSealTarget?.let { targets ->
        EncryptDialog(
            count = targets.size,
            onDismiss = { pqSealTarget = null },
            onConfirm = { pw, alg ->
                pqSealTarget = null
                val stem = targets.singleOrNull()?.let { File(it).name.substringBeforeLast('.') } ?: "archive"
                vm.sealPq(targets, stem, pw, alg)
            }
        )
    }

    sealOpen?.let { sealed ->
        SealOpenDialog(
            file = sealed,
            onDismiss = { sealOpen = null },
            onOpen = { plain ->
                sealOpen = null
                openFromList(plain, Offset.Zero)
            }
        )
    }

    // 插件执行结果
    pluginOutput?.let { text ->
        com.suibian.sunfile.ui.components.SunAlertDialog(
            onDismissRequest = { pluginOutput = null },
            containerColor = SunColors.Surface4,
            shape = SunShapes.Dialog,
            title = { Text("插件输出", color = SunColors.TextPrimary, fontSize = 15.sp) },
            text = {
                Column(
                    Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text,
                        color = SunColors.TextSecondary,
                        fontSize = 11.5.sp,
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                        lineHeight = 17.sp
                    )
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("plugin", text))
                    Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show()
                    pluginOutput = null
                }) { Text("复制", color = SunColors.Accent, fontSize = 13.sp) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { pluginOutput = null }) {
                    Text("关闭", color = SunColors.TextSecondary, fontSize = 13.sp)
                }
            }
        )
    }

    // 无法用系统应用打开时的兜底
    openFailure?.let { file ->
        if (openWithTarget == null) {
            OpenWithSheet(
                file = file,
                remembered = prefs.openWith[FileKinds.extensionOf(file)],
                onDismiss = { openFailure = null },
                onPick = { mode ->
                    openFailure = null
                    openWith(file, mode)
                },
                onPickAndRemember = { mode ->
                    vm.setOpenWith(FileKinds.extensionOf(file), mode)
                    openFailure = null
                    openWith(file, mode)
                },
                onSetDefault = { mode ->
                    vm.setOpenWith(FileKinds.extensionOf(file), mode)
                    openFailure = null
                    Toast.makeText(context, "已设为默认：${mode.label}", Toast.LENGTH_SHORT).show()
                },
                onManage = {
                    openFailure = null
                    sheet = SheetKind.OpenWithManager
                }
            )
        }
    }

    // 音乐播放器：居中弹窗，关掉后音乐继续
    if (musicOpen) {
        MusicDialog(onDismiss = { musicOpen = false })
    }

    // 侧边栏工具管理
    if (toolPicker) {
        ToolPickerDialog(
            selected = prefs.sidebarTools.ifEmpty { AppTool.DEFAULTS.map { it.id } },
            onDismiss = { toolPicker = false },
            onConfirm = { ids ->
                vm.prefsStore.setSidebarTools(ids)
                toolPicker = false
            }
        )
    }

    // 侧边栏：添加存储 / 分组管理
    storeDialog?.let { kind ->
        val store by StorageBook.config.collectAsStateWithLifecycle()
        StorageDialogHost(
            kind = kind,
            groups = store.groups,
            onDismiss = { storeDialog = null },
            onAddLocal = { name, path ->
                storeDialog = null
                /*
                 * 手输的路径先问一句「到底存不存在」。
                 * 不能只信 File.exists()：/data/data/com.termux 这种目录对普通身份是
                 * 「没权限」，File 会说不存在，而它其实在，只是要 Shizuku / Root。
                 * 真正不存在的路径直接挡下来，别让它变成侧边栏里一条点不开的项。
                 */
                scope.launch {
                    val clean = SafPath.normalize(path)
                    val state = withContext(Dispatchers.IO) { Shell.probe(clean) }
                    val msg = when (state) {
                        PathState.MISSING -> "路径不存在：$clean"
                        PathState.FILE -> "这是文件，不是目录：$clean"
                        else -> {
                            val ok = StorageBook.addLocal(name, clean)
                            when {
                                !ok -> "路径已存在"
                                state == PathState.DENIED -> "已添加 $clean，读取需要 Shizuku 或 Root"
                                else -> "已添加本地存储"
                            }
                        }
                    }
                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                }
            },
            onPickFolder = {
                storeDialog = null
                folderPicker.launch(null)
            },
            onAddNetwork = { name, uri, group, note, charset ->
                val ok = StorageBook.addNetwork(name, uri, group, null, note, charset)
                Toast.makeText(context, if (ok) "已添加网络存储" else "链接已存在", Toast.LENGTH_SHORT).show()
                storeDialog = null
            },
            onAddGroup = { name ->
                val ok = StorageBook.addGroup(name)
                Toast.makeText(context, if (ok) "已创建分组「$name」" else "分组已存在", Toast.LENGTH_SHORT).show()
                storeDialog = null
            },
            onRenameGroup = { from, to ->
                val ok = StorageBook.renameGroup(from, to)
                if (!ok) Toast.makeText(context, "重命名失败", Toast.LENGTH_SHORT).show()
            },
            onDeleteGroup = { StorageBook.removeGroup(it) }
        )
    }

    // 安装：先解析包信息让用户确认，再按设置里的四路开关选通道
    installTarget?.let { apk ->
        val meta = remember(apk.absolutePath) { com.suibian.sunfile.data.ApkInstaller.meta(context, apk) }
        val check = remember(apk.absolutePath) { com.suibian.sunfile.data.ApkInstaller.verify(context, apk) }
        val channels = remember(
            apk.absolutePath,
            prefs.installViaShizuku,
            prefs.installViaRoot,
            prefs.installViaDhizuku,
            prefs.installPriority
        ) { com.suibian.sunfile.data.ApkInstaller.plan(prefs, context) }
        com.suibian.sunfile.ui.components.SunAlertDialog(
            onDismissRequest = { installTarget = null },
            containerColor = SunColors.Surface4,
            shape = SunShapes.Dialog,
            title = {
                Text(
                    meta?.label ?: apk.name,
                    color = SunColors.TextPrimary,
                    fontSize = 15.sp,
                    maxLines = 1
                )
            },
            text = {
                Column {
                    if (check != null) {
                        Text(check, color = SunColors.Danger, fontSize = 11.5.sp, lineHeight = 17.sp)
                    } else {
                        Text(
                            meta?.packageName ?: apk.name,
                            color = SunColors.TextSecondary,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                        Spacer(Modifier.height(5.dp))
                        Text(
                            "版本 ${meta?.versionName ?: "?"}（${meta?.versionCode ?: 0}）· ${
                                android.text.format.Formatter.formatShortFileSize(context, apk.length())
                            }",
                            color = SunColors.TextTertiary,
                            fontSize = 10.5.sp
                        )
                        Spacer(Modifier.height(9.dp))
                        Text(
                            "通道 " + channels.joinToString(" → ") { it.label },
                            color = SunColors.Accent,
                            fontSize = 10.5.sp
                        )
                        if (channels.size == 1) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "Shizuku / Root 未就绪，将交给系统安装器确认。",
                                color = SunColors.TextTertiary,
                                fontSize = 9.5.sp
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Text(
                    "安装",
                    color = if (check != null) SunColors.TextTertiary else SunColors.Accent,
                    fontSize = 13.sp,
                    modifier = Modifier
                        .clip(SunShapes.Small)
                        .clickable(enabled = check == null) {
                            installTarget = null
                            installBusy = true
                            scope.launch {
                                runInstall(context, apk, prefs, installProgress) { installBusy = false }
                            }
                        }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                )
            },
            dismissButton = {
                Text(
                    "取消",
                    color = SunColors.TextSecondary,
                    fontSize = 13.sp,
                    modifier = Modifier
                        .clip(SunShapes.Small)
                        .clickable { installTarget = null }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        )
    }

    if (installBusy) {
        com.suibian.sunfile.ui.components.SunAlertDialog(
            onDismissRequest = {},
            containerColor = SunColors.Surface4,
            shape = SunShapes.Dialog,
            title = { Text("正在安装", color = SunColors.TextPrimary, fontSize = 15.sp) },
            text = {
                Column {
                    Text("正在把安装包交给目标通道…", color = SunColors.TextSecondary, fontSize = 11.5.sp)
                    Spacer(Modifier.height(10.dp))
                    val p by installProgress.collectAsStateWithLifecycle()
                    if (p >= 0f) {
                        androidx.compose.material3.LinearProgressIndicator(
                            progress = { p },
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        androidx.compose.material3.LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
            },
            confirmButton = {}
        )
    }

    // 搜索弹窗
    if (searchOpen) {
        SearchDialog(
            state = searchState,
            history = prefs.recentSearches,
            favorites = prefs.searchFavorites,
            showFavorites = prefs.inputFavorites,
            onDismiss = { searchOpen = false },
            onQueryChange = { vm.updateQuery(it) },
            onOptionsChange = { vm.setSearchOptions(it) },
            onSearch = { vm.startSearch() },
            onCancel = { vm.cancelSearch() },
            onResult = { entry ->
                searchOpen = false
                vm.revealPath(entry)
            },
            onHistoryPick = { vm.updateQuery(it) },
            onClearHistory = { vm.prefsStore.clearSearches() },
            onToggleFavorite = { vm.prefsStore.toggleSearchFavorite(it) },
            onRemoveFavorite = { vm.prefsStore.removeSearchFavorite(it) },
            onClearFavorites = { vm.prefsStore.clearSearchFavorites() }
        )
    }

    // 更新弹窗
    if (updateState !is UpdateState.Idle) {
        val st = updateState
        val silentChecking = st is UpdateState.Checking && st.silent
        if (!silentChecking) {
            UpdateDialog(
                state = st,
                currentVersion = BuildConfig.VERSION_NAME,
                onDownload = { info -> updateVm.download(info, prefs.useAccelerator) },
                onInstall = { apk -> updateVm.install(apk) },
                onOpenPermission = { updateVm.openPermissionSettings() },
                onRetry = { updateVm.check(silent = false, useAccelerator = prefs.useAccelerator) },
                onDismiss = { updateVm.dismiss() },
                onHistory = {
                    updateVm.dismiss()
                    go(Page.Changelog)
                }
            )
        }
    }

    // 主题切换的圆形扩散：挂在最上层，能盖住抽屉与查看器
    com.suibian.sunfile.ui.theme.ThemeRevealHost()
}

/** 从压缩包打开的文件：编辑保存后据此写回条目 */
/** 工具到页面的唯一映射：侧栏、网络工具弹窗共用一份，避免两处漂移 */
private fun toolPage(tool: AppTool): Page = when (tool) {
    AppTool.PLUGINS -> Page.Plugins
    AppTool.TERMINAL -> Page.Terminal
    AppTool.REMOTE -> Page.Remote
    AppTool.APPS -> Page.Apps
    AppTool.MCP -> Page.Mcp
    AppTool.COLOR -> Page.ColorPick
    AppTool.SIGN -> Page.Signing
    AppTool.SMALI -> Page.SmaliRef
    AppTool.PASSWORD -> Page.Passwords
    AppTool.MUSIC -> Page.Music
    AppTool.STREAM -> Page.Stream
    AppTool.PAYLOAD -> Page.Payload
    AppTool.SYSINFO -> Page.SysInfo
    AppTool.TRASH -> Page.Trash
    AppTool.XIAOJI -> Page.Xiaoji
    AppTool.EDITOR -> Page.Files
AppTool.GOD_HAND -> Page.GodHand
    else -> if (tool.id == "xiaoji") Page.Xiaoji else Page.Files
}

private data class ZipEdit(val zip: File, val entry: String, val temp: File, val hash: String)

private fun hashOf(file: File): String {
    val md = java.security.MessageDigest.getInstance("MD5")
    file.inputStream().use { input ->
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            md.update(buf, 0, n)
        }
    }
    return md.digest().joinToString("") { "%02x".format(it) }
}

// ---------------- 文件页 ----------------

@Composable
private fun FilesPage(
    panes: List<PaneState>,
    active: Int,
    scrollMemory: MutableMap<Pair<Int, String>, Pair<Int, Int>>,
    hasAccess: Boolean,
    storageUsed: Long,
    storageTotal: Long,
    clipboardCount: Int,
    bookmarks: List<String>,
    showHidden: Boolean,
    overflowOpen: Boolean,
    drawerOpen: Boolean,
    onRequestAccess: () -> Unit,
    onOpenDrawer: () -> Unit,
    onOverflowChange: (Boolean) -> Unit,
    onActivate: (Int) -> Unit,
    onPathClick: () -> Unit,
    onOpenEntry: (Int, FileEntry, Offset) -> Unit,
    onLongPress: (Int, FileEntry, Offset) -> Unit,
    onToggleSelect: (Int, FileEntry) -> Unit,
    onQuickSelect: (Int, Int) -> Unit,
    onDragSelect: (Int, Int, Int, Boolean) -> Unit,
    onUp: (Int) -> Unit,
    onRefresh: (Int) -> Unit,
    onToggleBookmark: (String) -> Unit,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onNew: () -> Unit,
    onSwap: () -> Unit,
    onSync: () -> Unit,
    onGoto: () -> Unit,
    onFilter: () -> Unit,
    onClearFilter: () -> Unit,
    onSelectionCopy: () -> Unit,
    onSelectionCut: () -> Unit,
    onSelectionDelete: () -> Unit,
    onSelectionRename: () -> Unit,
    onClearSelection: () -> Unit,
    onRefreshActive: () -> Unit,
    onSearch: () -> Unit,
    onSort: () -> Unit,
    onSelectAll: () -> Unit,
    onInvertSelection: () -> Unit,
    onSelectSimilar: () -> Unit,
    onToggleHidden: () -> Unit,
    onSettings: () -> Unit,
    onCheckUpdate: () -> Unit,
    onPaste: () -> Unit,
    onProperties: () -> Unit,
    onCompressSelection: () -> Unit,
    onBatchRename: () -> Unit,
    onChecksum: () -> Unit,
    onBookmarks: (Int) -> Unit,
    bookmarkSplit: Boolean,
    onApkInfo: () -> Unit,
    onChmod: () -> Unit,
    onShareSelection: () -> Unit,
    onCompareSelection: () -> Unit
) {
    val pane = panes[active]
    Column(
        Modifier
            .fillMaxSize()
            .navigationBarsPadding()
    ) {
        TopBar(
            pane = pane,
            storageUsed = storageUsed,
            storageTotal = storageTotal,
            overflowOpen = overflowOpen,
            showHidden = showHidden,
            drawerOpen = drawerOpen,
            clipboardCount = clipboardCount,
            bookmarks = bookmarks,
            onOverflowChange = onOverflowChange,
            onOpenDrawer = onOpenDrawer,
            onPathClick = onPathClick,
            onRefresh = onRefreshActive,
            onSearch = onSearch,
            onSort = onSort,
            onSelectAll = onSelectAll,
            onInvertSelection = onInvertSelection,
            onToggleHidden = onToggleHidden,
            onSwap = onSwap,
            onSettings = onSettings,
            onCheckUpdate = onCheckUpdate,
            onPaste = onPaste,
            onProperties = onProperties,
            onCompress = onCompressSelection,
            onBatchRename = onBatchRename,
            onChecksum = onChecksum,
            onBookmarks = onBookmarks,
            activeIndex = active,
            onApkInfo = onApkInfo,
            onChmod = onChmod,
            onToggleBookmark = onToggleBookmark
        )

        // 过滤状态条：只在生效时出现，一行说清过滤条件与剩余数量
        AnimatedVisibility(visible = pane.filter.isNotBlank(), enter = fadeIn(tween(Motion.Fast)), exit = fadeOut(tween(Motion.Fast))) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(32.dp)
                    .background(SunColors.AccentSoft)
                    .padding(start = 14.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "过滤  ${pane.filter}",
                    color = SunColors.Accent,
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text("${pane.entries.size} 项", color = SunColors.TextTertiary, fontSize = 10.sp)
                Icon(
                    Icons.Outlined.Close,
                    "清除过滤",
                    tint = SunColors.TextSecondary,
                    modifier = Modifier
                        .padding(start = 6.dp)
                        .size(15.dp)
                        .clickable { onClearFilter() }
                )
                Spacer(Modifier.width(6.dp))
            }
        }

        if (!hasAccess) GrantBanner(onRequestAccess)

        /*
         * 双栏主体：两栏之间没有缝，也没有外边距。
         *
         * 上一版为了「两块玻璃」给 Row 加了 8dp 内边距和 8dp 间隔，结果两栏
         * 与顶栏、底栏之间露出四条背景缝，看起来像浮在页面上的两张卡片。
         * 现在两栏直接拼成一块，中间只留 1dp 发丝线；上下与工具栏、底栏
         * 严丝合缝，滚动的文件行可以一直顶到屏幕边缘。
         */
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            Row(Modifier.fillMaxSize()) {
                PaneView(
                    index = 0,
                    pane = panes[0],
                    active = active == 0,
                    scrollMemory = scrollMemory,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onActivate = { onActivate(0) },
                    onOpen = { entry, origin -> onOpenEntry(0, entry, origin) },
                    onLongPress = { entry, origin -> onLongPress(0, entry, origin) },
                    onToggle = { onToggleSelect(0, it) },
                    onQuickSelect = { pos -> onQuickSelect(0, pos) },
                    onDragSelect = { a, b, off -> onDragSelect(0, a, b, off) },
                    onUp = { onUp(0) },
                    onRefresh = { onRefresh(0) }
                )
                Box(Modifier.fillMaxHeight().width(1.dp).background(SunColors.PaneDivider))
                PaneView(
                    index = 1,
                    pane = panes[1],
                    active = active == 1,
                    scrollMemory = scrollMemory,
                    modifier = Modifier.weight(1f),
                    onActivate = { onActivate(1) },
                    onOpen = { entry, origin -> onOpenEntry(1, entry, origin) },
                    onLongPress = { entry, origin -> onLongPress(1, entry, origin) },
                    onToggle = { onToggleSelect(1, it) },
                    onQuickSelect = { pos -> onQuickSelect(1, pos) },
                    onDragSelect = { a, b, off -> onDragSelect(1, a, b, off) },
                    onUp = { onUp(1) },
                    onRefresh = { onRefresh(1) }
                )
            }
            // 两栏与上下栏已经连成一块，再压一道投影反而会显出一条「假缝」，
            // 这里只保留极淡的顶部渐变，让内容滚动时有一点层次。
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(6.dp)
                    .background(
                        Brush.verticalGradient(
                            listOf(SunColors.BarShadow.copy(alpha = 0.18f), Color.Transparent)
                        )
                    )
            )
        }

        BottomBar(
            selectionMode = pane.selectionMode,
            selectedCount = pane.selected.size,
            canBack = pane.canBack,
            canForward = pane.canForward,
            canUp = pane.canUp,
            filterActive = pane.filter.isNotBlank(),
            onBack = onBack,
            onForward = onForward,
            onNew = onNew,
            onSync = onSync,
            onUp = { onUp(active) },
            onGoto = onGoto,
            onFilter = onFilter,
            onSwipeUp = onBookmarks,
            splitSwipe = bookmarkSplit,
            activeIndex = active,
            onCopy = onSelectionCopy,
            onCut = onSelectionCut,
            onDelete = onSelectionDelete,
            onRename = onSelectionRename,
            onSelectAll = onSelectAll,
            onInvert = onInvertSelection,
            onSimilar = onSelectSimilar,
            onCompress = onCompressSelection,
            onBatchRename = onBatchRename,
            onProperties = onProperties,
            onShare = onShareSelection,
            onCompare = onCompareSelection,
            onCancel = onClearSelection
        )
    }
}

// ---------------- 顶栏 ----------------

@Composable
private fun TopBar(
    pane: PaneState,
    storageUsed: Long,
    storageTotal: Long,
    overflowOpen: Boolean,
    showHidden: Boolean,
    drawerOpen: Boolean,
    clipboardCount: Int,
    bookmarks: List<String>,
    onOverflowChange: (Boolean) -> Unit,
    onOpenDrawer: () -> Unit,
    onPathClick: () -> Unit,
    onRefresh: () -> Unit,
    onSearch: () -> Unit,
    onSort: () -> Unit,
    onSelectAll: () -> Unit,
    onInvertSelection: () -> Unit,
    onToggleHidden: () -> Unit,
    onSwap: () -> Unit,
    onSettings: () -> Unit,
    onCheckUpdate: () -> Unit,
    onPaste: () -> Unit,
    onProperties: () -> Unit,
    onCompress: () -> Unit,
    onBatchRename: () -> Unit,
    onChecksum: () -> Unit,
    onBookmarks: (Int) -> Unit,
    activeIndex: Int,
    onApkInfo: () -> Unit,
    onChmod: () -> Unit,
    onToggleBookmark: (String) -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val barHairline = SunColors.Hairline
    Row(
        Modifier
            .fillMaxWidth()
            // 全站顶栏只认 topBarBackground() 一个入口，颜色不会在页面之间跑偏
            .topBarBackground()
            // 底色先铺满，再让状态栏高度算进栏内 —— 顶栏颜色一直延伸到屏幕最上沿
            .statusBarsPadding()
            .height(Mt.BarHeight)
            // 顶栏与列表之间一条 hairline：浅色顶栏和白卡片只有 2% 明度差，
            // 没有这条线的话内容会像从栏里漏出来
            .drawBehind {
                val t = 0.6.dp.toPx()
                val y = size.height - t / 2f
                drawLine(barHairline, Offset(0f, y), Offset(size.width, y), t)
            }
            .padding(start = 2.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(
            onClick = onOpenDrawer,
            interactionSource = interaction,
            modifier = Modifier.size(46.dp).pressScale(interaction, 0.88f)
        ) {
            HamburgerIcon(open = drawerOpen, tint = SunColors.OnTopBar, modifier = Modifier.size(22.dp))
        }

        Column(
            Modifier
                .weight(1f)
                .clip(SunShapes.Small)
                .clickable { onPathClick() }
                .padding(horizontal = 2.dp, vertical = 4.dp)
        ) {
            AnimatedContent(
                // 路径栏直接显示这一栏的真实路径：包内目录就是「…/GuiMusic_Web.zip/assets」
                targetState = pane.path,
                transitionSpec = {
                    (fadeIn(tween(Motion.Base)) + slideInVertically(tween(Motion.Base)) { it / 3 }) togetherWith
                        fadeOut(tween(Motion.Fast))
                },
                label = "path"
            ) { path ->
                // 路径太长时保留尾部（当前在哪一层最重要），前面用省略号收起来。
                // Compose 1.6 没有 StartEllipsis，所以自己按长度裁前段。
                val full = path.ifEmpty { "/" }
                val shown = tailOf(full, PATH_TAIL_BUDGET)
                Text(
                    shown,
                    color = SunColors.OnTopBar,
                    fontSize = Mt.titleSize(shown.length),
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 0.sp,
                    lineHeight = 20.sp,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Visible
                )
            }
            Spacer(Modifier.height(1.dp))
            // MT 的副标题就是一行纯文字，不挂图标，读起来更快
            Text(
                "文件夹: ${pane.dirCount} 文件: ${pane.fileCount} 储存:  ${Fmt.sizeCompact(storageUsed)}/${Fmt.sizeCompact(storageTotal)}",
                color = SunColors.OnTopBarMuted,
                fontSize = Mt.BarMeta,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Box {
            IconButton(onClick = { onOverflowChange(true) }, modifier = Modifier.size(46.dp)) {
                Icon(
                    Icons.Outlined.MoreVert,
                    contentDescription = "工具栏",
                    tint = SunColors.OnTopBar,
                    modifier = Modifier.size(21.dp)
                )
            }
            DropdownMenu(
                expanded = overflowOpen,
                onDismissRequest = { onOverflowChange(false) },
                modifier = Modifier.background(SunColors.Surface4, SunShapes.Medium),
                offset = androidx.compose.ui.unit.DpOffset(0.dp, 6.dp)
            ) {
                ToolMenuItem(Icons.Outlined.Refresh, "刷新", null) {
                    onOverflowChange(false); onRefresh()
                }
                ToolMenuItem(Icons.Outlined.Search, "搜索", null) {
                    onOverflowChange(false); onSearch()
                }
                ToolMenuItem(Icons.Outlined.Sort, "排序", "${pane.entries.size}") {
                    onOverflowChange(false); onSort()
                }
                ToolMenuItem(Icons.Outlined.SelectAll, "全选", null) {
                    onOverflowChange(false); onSelectAll()
                }
                ToolMenuItem(Icons.Outlined.SelectAll, "反选", null) {
                    onOverflowChange(false); onInvertSelection()
                }
                ToolMenuItem(
                    if (showHidden) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                    if (showHidden) "隐藏隐藏文件" else "显示隐藏文件",
                    null
                ) {
                    onOverflowChange(false); onToggleHidden()
                }
                ToolMenuItem(Icons.Outlined.SwapHoriz, "交换窗口", null) {
                    onOverflowChange(false); onSwap()
                }
                if (clipboardCount > 0) {
                    ToolMenuItem(Icons.Outlined.ContentPaste, "粘贴", "剪贴板 $clipboardCount 项") {
                        onOverflowChange(false); onPaste()
                    }
                }
                // 压缩包那一栏没有可收藏的本地路径；收藏落在包所在的目录上
                val bookmarkPath = pane.archive?.file?.parentFile?.absolutePath ?: pane.path
                ToolMenuItem(
                    if (bookmarks.contains(bookmarkPath)) Icons.Outlined.Star else Icons.Outlined.BookmarkBorder,
                    if (bookmarks.contains(bookmarkPath)) "取消收藏当前目录" else "收藏当前目录",
                    null
                ) {
                    onOverflowChange(false); onToggleBookmark(bookmarkPath)
                }
                ToolMenuItem(Icons.Outlined.BookmarkBorder, "收藏夹", null) {
                    onOverflowChange(false); onBookmarks(activeIndex)
                }
                if (pane.selected.size == 1) {
                    val only = pane.selected.firstOrNull()?.let { File(it) }
                    if (only != null && only.extension.equals("apk", true)) {
                        ToolMenuItem(Icons.Outlined.Terminal, "安装包信息", null) {
                            onOverflowChange(false); onApkInfo()
                        }
                    }
                    ToolMenuItem(Icons.Outlined.Info, "属性", null) {
                        onOverflowChange(false); onProperties()
                    }
                    ToolMenuItem(Icons.Outlined.Fingerprint, "校验和", null) {
                        onOverflowChange(false); onChecksum()
                    }
                    if (com.suibian.sunfile.data.Shell.rootAvailable) {
                        ToolMenuItem(Icons.Outlined.Terminal, "修改权限", "chmod") {
                            onOverflowChange(false); onChmod()
                        }
                    }
                }
                // 压缩包内条目不能再次打包，也不能批量改名（要改得逐条走包编辑接口）
                if (pane.selected.isNotEmpty() && pane.archive == null) {
                    ToolMenuItem(Icons.Outlined.Archive, "压缩为 ZIP", "${pane.selected.size}") {
                        onOverflowChange(false); onCompress()
                    }
                }
                if (pane.selected.size > 1 && pane.archive == null) {
                    ToolMenuItem(Icons.Outlined.DriveFileRenameOutline, "批量重命名", "${pane.selected.size}") {
                        onOverflowChange(false); onBatchRename()
                    }
                }
                ToolMenuItem(Icons.Outlined.Settings, "设置", null) {
                    onOverflowChange(false); onSettings()
                }
                ToolMenuItem(Icons.Outlined.SystemUpdate, "检查更新", "v${BuildConfig.VERSION_NAME}") {
                    onOverflowChange(false); onCheckUpdate()
                }
            }
        }
    }
}

@Composable
private fun ToolMenuItem(
    icon: ImageVector,
    title: String,
    subtitle: String?,
    onClick: () -> Unit
) {
    DropdownMenuItem(
        text = {
            Column {
                Text(title, color = SunColors.TextPrimary, fontSize = 13.sp)
                if (subtitle != null) {
                    Text(subtitle, color = SunColors.TextTertiary, fontSize = 9.5.sp)
                }
            }
        },
        leadingIcon = {
            Icon(icon, null, tint = SunColors.TextSecondary, modifier = Modifier.size(17.dp))
        },
        onClick = onClick,
        modifier = Modifier.heightIn(min = 44.dp)
    )
}

@Composable
private fun GrantBanner(onRequestAccess: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(SunColors.Warning.copy(alpha = if (SunColors.dark) 0.12f else 0.10f))
            .padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            "存储权限未开启",
            color = SunColors.Warning,
            fontSize = 10.sp,
            modifier = Modifier.weight(1f)
        )
        Text(
            "开启",
            color = SunColors.Accent,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier
                .clip(SunShapes.Small)
                .clickable { onRequestAccess() }
                .padding(horizontal = 9.dp, vertical = 4.dp)
        )
    }
}

// ---------------- 列表样式 ----------------

/** 列表外观设置：行高、文件名行数、时间格式。用 state 承载，改设置后列表立即重绘 */
data class ListStyle(
    val rowHeight: androidx.compose.ui.unit.Dp = Mt.RowHeight,
    val nameLines: Int = 1,
    val dateFormat: String = "yy-MM-dd HH:mm",
    val timeByCreated: Boolean = false
)

private object ListStyleHolder {
    var style by mutableStateOf(ListStyle())
}

/** 底栏下边距：为全面屏手势区留出的额外空间 */
private object BottomBarStyle {
    var extra by mutableStateOf(0.dp)
}

// ---------------- 单栏 ----------------

/**
 * 两栏之间只用一条与内容同色的细线分隔。
 * 聚焦状态改由栏底色与内容亮度表达，不再出现蓝色高亮线。
 */

@Composable
private fun PaneView(
    index: Int,
    pane: PaneState,
    active: Boolean,
    scrollMemory: MutableMap<Pair<Int, String>, Pair<Int, Int>>,
    modifier: Modifier = Modifier,
    onActivate: () -> Unit,
    onOpen: (FileEntry, Offset) -> Unit,
    onLongPress: (FileEntry, Offset) -> Unit,
    onToggle: (FileEntry) -> Unit,
    onQuickSelect: (Int) -> Unit,
    onDragSelect: (Int, Int, Boolean) -> Unit,
    onUp: () -> Unit,
    onRefresh: () -> Unit
) {
    /*
     * 两栏用同一块底色，焦点不靠「谁有深色背景」来表达。
     *
     * 以前聚焦栏铺 Surface1、非聚焦栏透出页面底色，在深色主题下就是一边亮一边黑，
     * 像两个不同层级的窗口。现在改成：两栏都铺同一层弱玻璃，聚焦栏只在
     * 顶部加一条强调色指示条 + 一圈细描边，眼睛一眼能找到焦点，两栏又保持对等。
     */
    val colors = SunColors
    val dark = colors.dark
    // 两栏都是同一层玻璃，聚焦栏只比另一栏亮 4–6 个百分点：
    // 眼睛能分出「现在在哪一栏」，又不会像两个不同层级的窗口。
    val glass = remember(colors, active) {
        colors.Surface1.copy(
            alpha = when {
                colors.wallpaper && dark -> if (active) 0.44f else 0.36f
                colors.wallpaper -> if (active) 0.56f else 0.46f
                dark -> if (active) 0.56f else 0.46f
                else -> if (active) 0.74f else 0.62f
            }
        )
    }
    val withWallpaper = colors.wallpaper
    val hairline = colors.Hairline
    val topSheen = remember(colors) {
        Brush.verticalGradient(
            0f to Color.White.copy(alpha = if (dark) 0.04f else 0.14f),
            0.5f to Color.Transparent
        )
    }
    // 焦点指示条的长度与透明度独立动画：切换时是「条子滑过去」而不是整栏换色
    val focusBar by animateFloatAsState(
        targetValue = if (active) 1f else 0f,
        animationSpec = tween(Motion.Base, easing = Motion.EaseOut),
        label = "paneFocus"
    )
    val contentAlpha by animateFloatAsState(
        targetValue = if (active) 1f else 0.82f,
        animationSpec = tween(Motion.Slow, easing = Motion.EaseOut),
        label = "paneAlpha"
    )
    val accent = colors.Accent

    Column(
        modifier
            .fillMaxHeight()
            .background(glass)
            .then(if (withWallpaper) Modifier.background(topSheen) else Modifier)
            .drawBehind {
                // 顶部焦点条：2dp 高，按动画值从中间往两边展开。
                // 这是两栏唯一的「聚焦」标记 —— 不再是描边、也不再换整块底色。
                if (focusBar > 0.01f) {
                    val w = size.width * 0.42f * focusBar
                    val cx = size.width / 2f
                    drawRoundRect(
                        color = accent.copy(alpha = 0.9f * focusBar),
                        topLeft = Offset(cx - w / 2f, 0f),
                        size = Size(w, 2.dp.toPx()),
                        cornerRadius = CornerRadius(1.dp.toPx())
                    )
                }
            }
            // 手指进入或按下即聚焦该栏，不消费事件，子项点击照常
            .pointerInput(index) {
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent(PointerEventPass.Initial)
                        when (e.type) {
                            PointerEventType.Enter,
                            PointerEventType.Move,
                            PointerEventType.Press -> onActivate()
                            else -> Unit
                        }
                    }
                }
            }
    ) {
        // 固定的「..」上级目录行
        UpRow(enabled = pane.canUp, onClick = { onActivate(); if (pane.canUp) onUp() })

        Box(Modifier.weight(1f).fillMaxWidth()) {
            PaneList(
                paneIndex = index,
                pane = pane,
                alpha = contentAlpha,
                scrollMemory = scrollMemory,
                onOpen = { entry, origin -> onActivate(); onOpen(entry, origin) },
                onLongPress = { entry, origin -> onActivate(); onLongPress(entry, origin) },
                onToggle = { entry -> onActivate(); onToggle(entry) },
                onQuickSelect = { pos -> onActivate(); onQuickSelect(pos) },
                onDragSelect = { a, b, off -> onActivate(); onDragSelect(a, b, off) },
                onRetry = { onActivate(); onRefresh() },
                onUp = { onActivate(); onUp() }
            )
        }
    }
}

@Composable
private fun UpRow(enabled: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        Modifier
            .fillMaxWidth()
            .height(46.dp)
            .pressScale(interaction, 0.99f)
            .clickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                enabled = enabled
            ) { onClick() }
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MaterialFileIcon(
            name = "..",
            isDir = true,
            size = 28.dp,
            modifier = Modifier.alpha(if (enabled) 1f else 0.35f)
        )
        Spacer(Modifier.width(13.dp))
        Text(
            "..",
            color = if (enabled) SunColors.TextPrimary else SunColors.TextTertiary.copy(alpha = 0.5f),
            fontSize = Mt.Name
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PaneList(
    paneIndex: Int,
    pane: PaneState,
    alpha: Float,
    scrollMemory: MutableMap<Pair<Int, String>, Pair<Int, Int>>,
    onOpen: (FileEntry, Offset) -> Unit,
    onLongPress: (FileEntry, Offset) -> Unit,
    onToggle: (FileEntry) -> Unit,
    onQuickSelect: (Int) -> Unit,
    onDragSelect: (Int, Int, Boolean) -> Unit,
    onRetry: () -> Unit,
    onUp: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    val positionKey = paneIndex to pane.path
    val listState = remember(positionKey) {
        val saved = scrollMemory[positionKey]
        androidx.compose.foundation.lazy.LazyListState(saved?.first ?: 0, saved?.second ?: 0)
    }
    val latestPane by rememberUpdatedState(pane)
    val latestRetry by rememberUpdatedState(onRetry)
    val latestQuickSelect by rememberUpdatedState(onQuickSelect)
    val latestDragSelect by rememberUpdatedState(onDragSelect)
    fun savePosition() {
        if (pane.path.isNotEmpty() && pane.entries.isNotEmpty()) {
            scrollMemory[positionKey] = listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset
        }
    }
    
    // 新产生的条目（复制、解压、添加到压缩包、新建）滚到可见位置并高亮。
    // 高亮由 stamp 驱动：同一个路径再次产生也会重新滚动；
    // 只有真正包含该条目的那一栏负责滚动和定时清除，另一栏不会抢着清掉高亮。
    androidx.compose.runtime.LaunchedEffect(WangJiScrollTarget.stamp, pane.entries) {
        val target = WangJiScrollTarget.path ?: return@LaunchedEffect
        val index = pane.entries.indexOfFirst { it.path == target }
        if (index == -1) return@LaunchedEffect
        listState.animateScrollToItem(index)
        kotlinx.coroutines.delay(4000)
        if (WangJiScrollTarget.path == target) WangJiScrollTarget.to(null)
    }
    
    // Keep the exact row and pixel offset for every pane/directory. The list state
    // survives leaving FilesPage because the map is owned by MainScreen.
    LaunchedEffect(listState, positionKey) {
        snapshotFlow {
            if (listState.layoutInfo.totalItemsCount > 0 &&
                latestPane.path == positionKey.second && !latestPane.loading
            ) listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset else null
        }.collect { position ->
            if (position != null) scrollMemory[positionKey] = position
        }
    }
    DisposableEffect(listState, positionKey) {
        onDispose {
            if (listState.layoutInfo.totalItemsCount > 0) {
                scrollMemory[positionKey] = listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset
            }
        }
    }

    // 每个窗格独立的下拉刷新状态，左右互不影响
    var pullTarget by remember(pane.path) { mutableStateOf(0f) }
    var isRefreshing by remember(pane.path) { mutableStateOf(false) }
    // 用动画值驱动位移：拖动与松手回弹、刷新结束收起都平滑，不闪跳
    val pullAnim by animateFloatAsState(
        targetValue = pullTarget,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "pullDistance"
    )
    val pullDistance = pullAnim

    AnimatedContent(
        targetState = pane.path,
        transitionSpec = {
            val dir = if (pane.navDirection >= 0) 1 else -1
            (fadeIn(tween(Motion.Base)) +
                slideInHorizontally(tween(Motion.Slow, easing = Motion.EaseOut)) { w -> dir * w / 6 }) togetherWith
                (fadeOut(tween(Motion.Fast)) +
                    slideOutHorizontally(tween(Motion.Base, easing = Motion.EaseIn)) { w -> -dir * w / 10 })
        },
        label = "paneList"
    ) { targetPath ->
        androidx.compose.runtime.key(targetPath) {
            when {
                (pane.loading || pane.path.isEmpty()) && pane.entries.isEmpty() -> ShimmerList(rows = 7)

                pane.notice != null && pane.entries.isEmpty() -> Column(
                    Modifier.fillMaxSize().padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    EmptyArt(EmptyMood.ERROR, size = 74.dp)
                    Spacer(Modifier.height(10.dp))
                    Text("无法读取", color = SunColors.TextPrimary, fontSize = 13.sp)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        pane.notice ?: "",
                        color = SunColors.TextTertiary,
                        fontSize = 10.sp,
                        lineHeight = 14.sp,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "返回上级",
                            color = SunColors.TextSecondary,
                            fontSize = 10.5.sp,
                            modifier = Modifier
                                .clip(SunShapes.Small)
                                .clickable { onUp() }
                                .padding(horizontal = 9.dp, vertical = 6.dp)
                        )
                        if (!com.suibian.sunfile.data.Shell.rootAvailable) {
                            Spacer(Modifier.width(4.dp))
                            val shizukuReady = com.suibian.sunfile.data.ShizukuBridge.usable()
                            Text(
                                if (shizukuReady) "用 Shizuku 读取" else "获取权限",
                                color = SunColors.TextPrimary,
                                fontSize = 10.5.sp,
                                modifier = Modifier
                                    .clip(SunShapes.Small)
                                    .background(SunColors.AccentSoft)
                                    .clickable {
                                        when {
                                            shizukuReady -> scope.launch {
                                                val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                                    com.suibian.sunfile.data.Shell.requestShizuku()
                                                }
                                                if (ok) onRetry()
                                            }
                                            com.suibian.sunfile.data.ShizukuBridge.running() ->
                                                com.suibian.sunfile.data.ShizukuBridge.requestPermission()
                                            else -> scope.launch {
                                                val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                                    com.suibian.sunfile.data.Shell.requestSu()
                                                }
                                                Toast.makeText(
                                                    context,
                                                    if (ok) "已获得 Root" else "未获得 Root",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                                if (ok) onRetry()
                                            }
                                        }
                                    }
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                }

                pane.error != null && pane.entries.isEmpty() -> Column(
                    Modifier.fillMaxSize().padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    EmptyArt(EmptyMood.ERROR, size = 72.dp)
                    Spacer(Modifier.height(10.dp))
                    Text("打开失败", color = SunColors.TextPrimary, fontSize = 13.5.sp)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        pane.error ?: "",
                        color = SunColors.TextTertiary,
                        fontSize = 10.5.sp,
                        lineHeight = 15.sp,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "重试",
                        color = SunColors.Accent,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .clip(SunShapes.Small)
                            .clickable { onRetry() }
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }

                pane.entries.isEmpty() -> Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    EmptyArt(EmptyMood.FOLDER, size = 88.dp)
                    Spacer(Modifier.height(12.dp))
                    Text("这个文件夹是空的", color = SunColors.TextPrimary, fontSize = 13.sp)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "点底栏的「新建」放点东西进来",
                        color = SunColors.TextTertiary,
                        fontSize = 11.sp
                    )
                }

                else -> {
                    // 👇 核心外层：接管所有触摸手势
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(pane.path, pane.entries.size) {
                                val threshold = 26.dp.toPx()
                                fun indexAt(y: Float): Int {
                                    val items = listState.layoutInfo.visibleItemsInfo
                                    if (items.isEmpty()) return -1
                                    for (v in items) if (y >= v.offset && y < v.offset + v.size) return v.index
                                    return if (y < items.first().offset) items.first().index else items.last().index
                                }
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                    var dx = 0f
                                    var dy = 0f
                                    var active = false
                                    var anchor = -1
                                    var deselect = false
                                    
                                    // 用于下拉刷新的变量
                                    var isDragRefresh = false

                                    while (true) {
                                        val e = awaitPointerEvent(PointerEventPass.Initial)
                                        val c = e.changes.firstOrNull() ?: break
                                        if (c.changedToUpIgnoreConsumed()) break
                                        // Read raw pointer movement; LazyColumn may consume positionChange
                                        // before this Initial-pass gesture handler sees it.
                                        val d = c.position - c.previousPosition
                                        
                                        // 1. 如果已经触发多选，拦截
                                        if (!active) {
                                            dx += d.x
                                            dy += d.y
                                            if (kotlin.math.abs(dx) > threshold &&
                                                kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.3f
                                            ) {
                                                val pos = indexAt(down.position.y)
                                                if (pos >= 0) {
                                                    active = true
                                                    anchor = pos
                                                    deselect = latestPane.entries.getOrNull(pos)
                                                        ?.let { latestPane.selected.contains(it.path) } == true
                                                    if (!deselect) latestQuickSelect(pos)
                                                }
                                            }
                                        }
                                        
                                        if (active) {
                                            c.consume()
                                            val cur = indexAt(c.position.y)
                                            if (cur >= 0 && anchor >= 0) latestDragSelect(anchor, cur, deselect)
                                        } else {
                                            // 2. 没触发多选时判断下拉刷新：整个列表只要在最顶端，
                                            //    任意位置向下拖动都能拉，不再限制必须从屏幕顶部 120dp 内起手
                                            if (!listState.canScrollBackward && !isRefreshing) {
                                                if (d.y > 0 || pullTarget > 0) {
                                                    isDragRefresh = true
                                                    pullTarget = (pullTarget + d.y * 0.5f).coerceAtLeast(0f)
                                                    c.consume() // 吃掉手势，不让列表滚
                                                }
                                            }
                                        }
                                    }
                                    
                                    // 👇 松手后的逻辑（彻底解决卡住不回弹）
                                    if (isDragRefresh || pullTarget > 0f) {
                                        if (pullTarget > 100f && !isRefreshing) {
                                            isRefreshing = true
                                            pullTarget = 60f
                                            onRetry()
                                            scope.launch {
                                                kotlinx.coroutines.delay(1000)
                                                isRefreshing = false
                                                pullTarget = 0f // 动画回弹
                                            }
                                        } else {
                                            pullTarget = 0f // 未达阈值：交给动画回弹
                                        }
                                    }
                                }
                            }
                    ) {
                        LazyColumn(
                            state = listState,
                            contentPadding = PaddingValues(bottom = 8.dp),
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    translationY = pullDistance
                                }
                        ) {
                            items(pane.entries, key = { it.path }) { entry ->
                                FileRow(
                                    modifier = Modifier.animateItemPlacement(),
                                    entry = entry,
                                    selected = pane.selected.contains(entry.path),
                                    selectionMode = pane.selectionMode,
                                    alpha = alpha,
                                    onClick = { origin ->
                                        if (pane.selectionMode) onToggle(entry) else onOpen(entry, origin)
                                    },
                                    onLongClick = { origin -> onLongPress(entry, origin) }
                                )
                            }
                        }

                        FileListScrollbar(
                            state = listState,
                            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp)
                        )

                        // 3. 粘性水滴层：位移用动画值，回弹/收起时不会闪没
                        if (pullAnim > 0f || isRefreshing) {
                            val stickyY = with(LocalDensity.current) { 8.dp.toPx() }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(100.dp)
                                    .align(Alignment.TopCenter)
                                    .graphicsLayer {
                                        // 粘性水滴：跟手移动，但顶部吸附——刷新阈值后固定在顶部不再被推走
                                        val follow = if (isRefreshing) stickyY else (pullDistance * 0.55f - 40f)
                                        translationY = follow.coerceAtLeast(if (isRefreshing) stickyY else -40f)
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                WaterDropIndicator(
                                    pullDistance = pullDistance,
                                    isRefreshing = isRefreshing,
                                    dropColor = SunColors.Accent // 使用您的主题色
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
/** 文件列表的竖向滚动条：位置跟随列表，可拖动，滚动结束后自动隐藏。 */
@Composable
private fun FileListScrollbar(state: LazyListState, modifier: Modifier = Modifier) {
    var visible by remember(state) { mutableStateOf(false) }
    var version by remember(state) { androidx.compose.runtime.mutableIntStateOf(0) }
    LaunchedEffect(state) {
        snapshotFlow { Triple(state.isScrollInProgress, state.firstVisibleItemIndex, state.firstVisibleItemScrollOffset) }
            .collect { moving ->
                if (moving.first) {
                    visible = true
                    version++
                }
            }
    }
    LaunchedEffect(version) {
        if (version == 0) return@LaunchedEffect
        delay(900)
        visible = false
    }
    if (!visible) return
    val info = state.layoutInfo
    val total = info.totalItemsCount
    if (total == 0) return
    val viewport = (info.viewportEndOffset - info.viewportStartOffset).coerceAtLeast(1)
    val average = info.visibleItemsInfo.map { it.size }.average().toFloat()
        .takeIf { it.isFinite() && it > 0f } ?: 1f
    val contentPx = (average * total).coerceAtLeast(viewport.toFloat())
    val maxScrollPx = (contentPx - viewport).coerceAtLeast(1f)
    val fraction = when {
        !state.canScrollBackward -> 0f
        !state.canScrollForward -> 1f
        else -> ((state.firstVisibleItemIndex * average + state.firstVisibleItemScrollOffset) / maxScrollPx)
            .coerceIn(0f, 1f)
    }
    BoxWithConstraints(modifier.width(10.dp)) {
        val density = LocalDensity.current
        val trackHeightPx = with(density) { maxHeight.toPx() }
        val thumbHeight = 28.dp.coerceAtMost(maxHeight)
        val thumbHeightPx = with(density) { thumbHeight.toPx() }
        val travel = (maxHeight - thumbHeight).coerceAtLeast(0.dp)
        Box(
            Modifier.width(maxWidth).height(thumbHeight).offset(y = travel * fraction)
                .padding(1.dp).background(Color(0x88000000), RoundedCornerShape(4.dp))
                .pointerInput(trackHeightPx, thumbHeightPx) {
                    detectVerticalDragGestures(
                        onDragStart = { visible = true; version++ },
                        onDragEnd = { version++ },
                        onDragCancel = { version++ }
                    ) { change, drag ->
                        change.consume()
                        version++
                        val info = state.layoutInfo
                        val viewport = (info.viewportEndOffset - info.viewportStartOffset).coerceAtLeast(1)
                        val average = info.visibleItemsInfo.map { it.size }.average().toFloat()
                            .takeIf { it.isFinite() && it > 0f } ?: 1f
                        val maxScroll = ((average * info.totalItemsCount) - viewport).coerceAtLeast(1f)
                        val travelPx = (trackHeightPx - thumbHeightPx).coerceAtLeast(1f)
                        state.dispatchRawDelta(drag * maxScroll / travelPx)
                    }
                }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileRow(
    modifier: Modifier = Modifier,
    entry: FileEntry,
    selected: Boolean,
    selectionMode: Boolean,
    alpha: Float,
    onClick: (Offset) -> Unit,
    onLongClick: (Offset) -> Unit
) {
    val style = ListStyleHolder.style
    val skin = SunSkin
    val accent = SunColors.Accent
    val isDark = SunColors.dark
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    var rowOrigin by remember { mutableStateOf(Offset.Zero) }
// 👇 强行判断当前这一行，是不是咱们刚刚新建出来的那个文件/文件夹
val isNewlyCreated = entry.path == WangJiScrollTarget.path

val bg by animateColorAsState(
    targetValue = when {
        // 👇 核心修改：只要是多选选中的，或者刚刚新建的，统统给我亮起蓝色底！
        selected || isNewlyCreated -> SunColors.Selected
        
        // 高亮模板不扩散水波纹，按压时整行压暗一层，更接近像素级管理器的手感
        skin.press == PressMode.TINT && pressed -> SunColors.Hover
        else -> Color.Transparent
    },
    animationSpec = tween(Motion.Fast),
    label = "rowBg"
)
    val ripple = if (skin.press == PressMode.RIPPLE) LocalIndication.current else null
    val insetStart = skin.rowGutter + skin.rowIcon + 11.dp
    Row(
        modifier
            .fillMaxWidth()
            .height(style.rowHeight)
            .background(bg)
            // 文件行之间不绘制横向分隔线；选中态只靠整行背景色表达。
            .onGloballyPositioned { coords ->
                val pos = coords.localToRoot(Offset.Zero)
                rowOrigin = Offset(pos.x + 40f, pos.y + coords.size.height / 2f)
            }
            .pressScale(interaction, if (skin.press == PressMode.SCALE) 0.985f else 1f)
            .combinedClickable(
                interactionSource = interaction,
                indication = ripple,
                onLongClick = { onLongClick(rowOrigin) },
                onClick = { onClick(rowOrigin) }
            )
            .padding(start = skin.rowGutter, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FileTypeBadge(
            file = entry.file,
            isDir = entry.isDir,
            size = skin.rowIcon,
            locked = entry.encrypted,
            modifier = Modifier.alpha((if (entry.canRead) 1f else 0.45f) * alpha)
        )
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text(
                entry.name,
                color = when {
                    // 选中只换底，字仍是那支蓝；浅蓝底上蓝字的对比度已够
                    !entry.canRead -> SunColors.TextTertiary
                    else -> SunColors.FileName
                },
                fontSize = skin.nameSize,
                fontWeight = if (selected) FontWeight.Medium else skin.nameWeight,
                letterSpacing = skin.letterGap,
                maxLines = style.nameLines,
                lineHeight = (skin.nameSize.value + 3).sp,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            val stamp = if (style.timeByCreated && entry.created > 0) entry.created else entry.lastModified
            Text(
                if (entry.isDir) {
                    Fmt.timeAs(stamp, style.dateFormat)
                } else {
                    // MT 的顺序：先时间后大小，扫一眼就能比出「什么时候、多大」
                    Fmt.timeAs(stamp, style.dateFormat) + " " + Fmt.sizeCompact(entry.size)
                },
                color = SunColors.FileMeta,
                fontSize = skin.meta,
                // 纸墨模板用等宽元信息：时间与大小按列对齐，扫读时不用逐字比长度
                fontFamily = if (skin.metaMono) FontFamily.Monospace else FontFamily.Default,
                letterSpacing = if (skin.metaMono) 0.sp else 0.05.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (selectionMode) {
            DrawCheck(
                checked = selected,
                modifier = Modifier.size(18.dp).padding(end = 2.dp),
                background = SunColors.Accent
            )
            Spacer(Modifier.width(5.dp))
        }
    }
}

// ---------------- 底栏 ----------------

@Composable
private fun BottomBar(
    selectionMode: Boolean,
    selectedCount: Int,
    canBack: Boolean,
    canForward: Boolean,
    canUp: Boolean,
    filterActive: Boolean,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onNew: () -> Unit,
    onSync: () -> Unit,
    onUp: () -> Unit,
    onGoto: () -> Unit,
    onFilter: () -> Unit,
    onSwipeUp: (Int) -> Unit,
    splitSwipe: Boolean,
    activeIndex: Int,
    onCopy: () -> Unit,
    onCut: () -> Unit,
    onDelete: () -> Unit,
    onRename: () -> Unit,
    onSelectAll: () -> Unit,
    onInvert: () -> Unit,
    onSimilar: () -> Unit,
    onCompress: () -> Unit,
    onBatchRename: () -> Unit,
    onProperties: () -> Unit,
    onShare: () -> Unit,
    onCompare: () -> Unit,
    onCancel: () -> Unit
) {
    var moreOpen by remember { mutableStateOf(false) }
    val hairline = SunColors.Hairline
    Column(
        Modifier
            .fillMaxWidth()
            // 底栏用比面板深一档的面色 + 上沿细线，和双栏面板明确分层
            .background(SunColors.Surface2)
            .drawBehind {
                val stroke = 0.6.dp.toPx()
                drawLine(
                    hairline,
                    Offset(0f, stroke / 2),
                    Offset(size.width, stroke / 2),
                    stroke
                )
            }
            .animateContentSize()
            .padding(bottom = BottomBarStyle.extra)
            // 从底栏上滑打开书签，与 MT 一致；不消费事件，图标点击照常
            .pointerInput(Unit) {
                val threshold = 22.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    val startX = down.position.x
                    var dy = 0f
                    var fired = false
                    while (true) {
                        val e = awaitPointerEvent(PointerEventPass.Initial)
                        val c = e.changes.firstOrNull() ?: break
                        if (c.changedToUpIgnoreConsumed()) break
                        dy += c.positionChange().y
                        if (!fired && dy < -threshold) {
                            fired = true
                            // 关闭「分左右」时永远打开当前栏；打开后按上滑起点落在哪半屏决定
                            val side = if (splitSwipe) {
                                if (startX < size.width / 2f) 0 else 1
                            } else {
                                activeIndex
                            }
                            onSwipeUp(side)
                        }
                    }
                }
            }
    ) {
        AnimatedVisibility(visible = selectionMode) {
            Row(
                Modifier.fillMaxWidth().height(34.dp).padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("已选 $selectedCount 项", color = SunColors.Accent, fontSize = 11.5.sp)
                Spacer(Modifier.weight(1f))
                MiniChip("全选", onSelectAll)
                MiniChip("反选", onInvert)
                MiniChip("类选", onSimilar)
            }
        }
        AnimatedContent(
            targetState = selectionMode,
            transitionSpec = {
                (fadeIn(tween(Motion.Base)) + slideInVertically(tween(Motion.Base)) { it / 3 }) togetherWith
                    fadeOut(tween(Motion.Fast))
            },
            label = "bottomBar"
        ) { selecting ->
            Row(
                Modifier.fillMaxWidth().height(Mt.BottomHeight),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                if (!selecting) {
                    BarIcon(Icons.AutoMirrored.Outlined.ArrowBack, "后退", canBack, onBack)
                    BarIcon(Icons.AutoMirrored.Outlined.ArrowForward, "前进", canForward, onForward)
Box(Modifier.padding(start = 12.dp)) {
    BarIcon(Icons.Outlined.Add, "新建", true, onNew)
}
                    BarIcon(
                        Icons.Outlined.SwapHoriz,
                        "同步窗口（长按过滤）",
                        true,
                        onSync,
                        active = filterActive,
                        onLongClick = onFilter
                    )
                    BarIcon(Icons.Outlined.ArrowUpward, "上一级（长按跳转路径）", canUp, onUp, onLongClick = onGoto)
                } else {
                    BarIcon(Icons.Outlined.ContentCopy, "复制", true, onCopy)
                    BarIcon(Icons.Outlined.ContentCut, "剪切", true, onCut)
                    BarIcon(Icons.Outlined.DriveFileRenameOutline, "重命名", selectedCount == 1, onRename)
                    BarIcon(Icons.Outlined.Delete, "删除", true, onDelete, danger = true)
                    Box {
                        BarIcon(Icons.Outlined.MoreVert, "更多", true, { moreOpen = true })
                        DropdownMenu(expanded = moreOpen, onDismissRequest = { moreOpen = false }) {
                            MenuLine("压缩", Icons.Outlined.Archive) { moreOpen = false; onCompress() }
                            MenuLine("批量重命名", Icons.Outlined.DriveFileRenameOutline) { moreOpen = false; onBatchRename() }
                            MenuLine("分享", Icons.Outlined.Share) { moreOpen = false; onShare() }
                            if (selectedCount == 2) {
                                MenuLine("对比分析器", Icons.Outlined.SwapHoriz) { moreOpen = false; onCompare() }
                            }
                            MenuLine("属性", Icons.Outlined.Info) { moreOpen = false; onProperties() }
                            MenuLine("取消选择", Icons.Outlined.Close) { moreOpen = false; onCancel() }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MenuLine(label: String, icon: ImageVector, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(label, color = SunColors.TextPrimary, fontSize = 12.5.sp) },
        leadingIcon = { Icon(icon, null, tint = SunColors.TextSecondary, modifier = Modifier.size(17.dp)) },
        onClick = onClick
    )
}

@Composable
private fun MiniChip(label: String, onClick: () -> Unit) {
    Text(
        label,
        color = SunColors.TextSecondary,
        fontSize = 11.sp,
        modifier = Modifier
            .padding(start = 7.dp)
            .clip(SunShapes.Small)
            .background(SunColors.Surface3)
            .clickable { onClick() }
            .padding(horizontal = 9.dp, vertical = 4.dp)
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BarIcon(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    danger: Boolean = false,
    active: Boolean = false,
    onLongClick: (() -> Unit)? = null
) {
    val interaction = remember { MutableInteractionSource() }
    val tint = when {
        !enabled -> SunColors.TextTertiary.copy(alpha = 0.35f)
        danger -> SunColors.Danger
        active -> SunColors.Accent
        else -> SunColors.TextSecondary
    }
    Box(
        Modifier
            .size(46.dp)
            .clip(CircleShape)
            // 激活项（如过滤开关）给一层浅蓝底：底栏没有"当前页"概念，
            // 但用户需要一眼看出哪个开关是开的
            .background(if (active) SunColors.Selected else Color.Transparent)
            .pressScale(interaction, 0.86f)
            .combinedClickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                enabled = enabled,
                onLongClick = onLongClick,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(22.dp)
        )
    }
}

// ---------------- 进度浮层 ----------------

@Composable
private fun BusyBar(
    op: com.suibian.sunfile.vm.OpState,
    onCancel: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp),
        color = SunColors.Surface4,
        shape = SunShapes.Dialog,
        border = androidx.compose.foundation.BorderStroke(1.dp, SunColors.Hairline)
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(op.title, color = SunColors.TextPrimary, fontSize = 11.5.sp)
                Spacer(Modifier.weight(1f))
                Text(
                    "${(op.progress * 100).toInt()}%",
                    color = if (op.progress >= 1f) SunColors.SuccessText else SunColors.Accent,
                    style = NumberStyle
                )
                if (onCancel != null) {
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "取消", color = SunColors.Danger, fontSize = 11.sp,
                        modifier = Modifier.clickable { onCancel() }
                    )
                }
            }
            Spacer(Modifier.height(7.dp))
            // 蓝到霓虹青的渐变只在这条 4dp 高的条上出现；
            // 完成转绿，颜色在这里承担语义，不是装饰
            GradientBar(
                progress = op.progress,
                done = op.progress >= 1f,
                modifier = Modifier.fillMaxWidth().height(4.dp)
            )
            if (op.currentFile.isNotEmpty() || op.detail.isNotEmpty()) {
                Spacer(Modifier.height(5.dp))
                Text(
                    listOf(op.currentFile, op.detail).filter { it.isNotEmpty() }.joinToString(" · "),
                    color = SunColors.TextSecondary,
                    fontSize = 9.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/** 传输进度条：渐变填充 + 轨道，完成时整条转绿 */
@Composable
private fun GradientBar(progress: Float, done: Boolean, modifier: Modifier = Modifier) {
    val p = progress.coerceIn(0f, 1f)
    val track = SunColors.Surface2
    val accent = SunColors.Accent
    val neon = SunColors.Neon
    val success = SunColors.Success
    Canvas(modifier) {
        val h = size.height
        val r = androidx.compose.ui.geometry.CornerRadius(h / 2f)
        drawRoundRect(track, size = size, cornerRadius = r)
        if (p <= 0.001f) return@Canvas
        val brush = if (done) {
            Brush.horizontalGradient(listOf(success, success))
        } else {
            Brush.horizontalGradient(listOf(accent, neon))
        }
        drawRoundRect(
            brush,
            size = androidx.compose.ui.geometry.Size(size.width * p, h),
            cornerRadius = r
        )
    }
}

// ---------------- 工具函数 ----------------

/** smb / ftp / webdav 这些自定义 scheme 系统浏览器认不出，转成可打开的等价链接 */
private fun normalizeLink(uri: String): String {
    val lower = uri.lowercase()
    return when {
        lower.startsWith("webdav://") -> "http://" + uri.substringAfter("://")
        lower.startsWith("webdavs://") -> "https://" + uri.substringAfter("://")
        else -> uri
    }
}

/** 长路径中段省略，保留可读的尾部目录名 */
internal fun compactPath(path: String): String {
    if (path.isEmpty()) return "/"
    if (path.length <= 34) return path
    val tail = path.takeLast(30)
    val cut = tail.indexOf('/')
    return "…" + if (cut >= 0) tail.substring(cut) else tail
}

internal fun openExternally(context: Context, file: File): Boolean {
    val mime = FileRepo.mimeOf(file)
    return runCatching {
        val uri: Uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        true
    }.getOrDefault(false)
}

/** 调用系统安装器安装 APK */
internal fun installApk(context: Context, file: File): Boolean {
    return runCatching {
        val uri: Uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        true
    }.getOrDefault(false)
}

internal fun shareFiles(context: Context, files: List<File>): Boolean {
    if (files.isEmpty()) return false
    return runCatching {
        val uris = ArrayList<android.net.Uri>(files.size)
        for (f in files) {
            uris.add(FileProvider.getUriForFile(context, context.packageName + ".fileprovider", f))
        }
        val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "*/*"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "分享 ${files.size} 个文件"))
        true
    }.getOrDefault(false)
}

internal fun shareFile(context: Context, file: File): Boolean {
    return runCatching {
        val uri: Uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = FileRepo.mimeOf(file)
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "分享 ${file.name}"))
        true
    }.getOrDefault(false)
}

/** 统一的安装执行与结果提示。放在 Composable 外，避免每次重组都新建闭包。 */
private suspend fun runInstall(
    context: Context,
    apk: File,
    prefs: com.suibian.sunfile.data.AppPrefs,
    progress: kotlinx.coroutines.flow.MutableStateFlow<Float>,
    onDone: () -> Unit
) {
    val outcome = runCatching {
        com.suibian.sunfile.data.ApkInstaller.install(context, apk, prefs, progress)
    }.getOrElse {
        com.suibian.sunfile.data.ApkInstaller.Outcome.Failed(
            com.suibian.sunfile.data.ApkInstaller.Channel.SYSTEM,
            it.message ?: "安装失败"
        )
    }
    progress.value = -1f
    onDone()
    val msg = when (outcome) {
        is com.suibian.sunfile.data.ApkInstaller.Outcome.Installed ->
            "${outcome.channel.label} 安装完成"
        is com.suibian.sunfile.data.ApkInstaller.Outcome.Launched ->
            "已交给系统安装器确认"
        is com.suibian.sunfile.data.ApkInstaller.Outcome.Failed ->
            "${outcome.channel.label}：${outcome.message}"
    }
    android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_LONG).show()
}
@Composable
fun WangJiCreateDialog(
    onDismiss: () -> Unit,
    onCreateFile: (String) -> Unit,
    onCreateFolder: (String) -> Unit
) {
    var name by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }
    val focusRequester = androidx.compose.runtime.remember { androidx.compose.ui.focus.FocusRequester() }
    val keyboardController = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    
    androidx.compose.runtime.LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(100)
        focusRequester.requestFocus()
        keyboardController?.show()
    }

    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        androidx.compose.material3.Surface(
            modifier = Modifier.fillMaxWidth(0.85f),
            shape = com.suibian.sunfile.ui.theme.SunShapes.Dialog,
            color = com.suibian.sunfile.ui.theme.SunColors.Surface4,
            tonalElevation = 8.dp
        ) {
            androidx.compose.foundation.layout.Column(
                modifier = Modifier.padding(16.dp)
            ) {
                androidx.compose.material3.Text(
                    "新建", 
                    color = com.suibian.sunfile.ui.theme.SunColors.TextPrimary, 
                    fontSize = 16.sp, 
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                )
                androidx.compose.foundation.layout.Spacer(modifier = Modifier.height(12.dp))
                
                androidx.compose.material3.OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    placeholder = { androidx.compose.material3.Text("输入名称...", color = com.suibian.sunfile.ui.theme.SunColors.TextTertiary, fontSize = 13.sp) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester),
                    colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = com.suibian.sunfile.ui.theme.SunColors.Accent,
                        unfocusedBorderColor = com.suibian.sunfile.ui.theme.SunColors.Hairline,
                        cursorColor = com.suibian.sunfile.ui.theme.SunColors.Accent,
                        focusedContainerColor = com.suibian.sunfile.ui.theme.SunColors.Accent.copy(alpha = 0.05f)
                    )
                )
                
                androidx.compose.foundation.layout.Spacer(modifier = Modifier.height(16.dp))
                
                androidx.compose.foundation.layout.Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween,
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                ) {
                    androidx.compose.material3.TextButton(onClick = onDismiss) {
                        androidx.compose.material3.Text("取消", color = com.suibian.sunfile.ui.theme.SunColors.TextSecondary, fontSize = 14.sp)
                    }
                    
                    androidx.compose.foundation.layout.Row {
                        androidx.compose.material3.TextButton(onClick = { if (name.isNotBlank()) onCreateFolder(name) }) {
                            androidx.compose.material3.Text("文件夹", color = com.suibian.sunfile.ui.theme.SunColors.Accent, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium, fontSize = 14.sp)
                        }
                        androidx.compose.material3.TextButton(onClick = { if (name.isNotBlank()) onCreateFile(name) }) {
                            androidx.compose.material3.Text("文件", color = com.suibian.sunfile.ui.theme.SunColors.Accent, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium, fontSize = 14.sp)
                        }
                    }
                }
            }
        }
    }
}
@Composable
fun WaterDropIndicator(
    pullDistance: Float,
    isRefreshing: Boolean,
    dropColor: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier
) {
    if (pullDistance <= 0f && !isRefreshing) return

    val scale by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (isRefreshing) 1f else (pullDistance / 150f).coerceIn(0.2f, 1f),
        animationSpec = androidx.compose.animation.core.spring(
            dampingRatio = androidx.compose.animation.core.Spring.DampingRatioMediumBouncy,
            stiffness = androidx.compose.animation.core.Spring.StiffnessLow
        ),
        label = "dropScale"
    )

    // 刷新时旋转
    val rotation by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (isRefreshing) 360f else 0f,
        animationSpec = if (isRefreshing) {
            androidx.compose.animation.core.infiniteRepeatable(
                androidx.compose.animation.core.tween(1000, easing = androidx.compose.animation.core.LinearEasing)
            )
        } else {
            androidx.compose.animation.core.tween(0)
        },
        label = "dropRotation"
    )

    Box(
        modifier = modifier
            .size(40.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                rotationZ = rotation
            },
        contentAlignment = Alignment.Center
    ) {
        androidx.compose.foundation.Canvas(modifier = Modifier.fillMaxSize()) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            val radius = size.minDimension / 2.5f

            // 1. 水滴形状：用 Path 画一个上面尖、下面圆的形状
            val path = androidx.compose.ui.graphics.Path().apply {
                moveTo(cx, 0f) // 尖顶
                quadraticBezierTo(cx - radius, cy, cx - radius, cy + radius * 0.5f) // 左侧曲线
                arcTo(
                    rect = androidx.compose.ui.geometry.Rect(cx - radius, cy, cx + radius, cy + radius * 2),
                    startAngleDegrees = 180f,
                    sweepAngleDegrees = 180f,
                    forceMoveTo = false
                )
                quadraticBezierTo(cx + radius, cy, cx, 0f) // 右侧曲线
                close()
            }

            // 绘制水滴
            drawPath(
                path = path,
                color = dropColor
            )
            
            // 发光效果
            drawPath(
                path = path,
                color = dropColor.copy(alpha = 0.3f),
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 4f)
            )

            // 高光点
            drawCircle(
                color = androidx.compose.ui.graphics.Color(0xFFD8B4FE).copy(alpha = 0.9f),
                radius = radius * 0.25f,
                center = androidx.compose.ui.geometry.Offset(cx - radius * 0.2f, cy + radius * 0.3f)
            )
        }
    }
}
