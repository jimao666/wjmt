package com.suibian.sunfile.vm

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.suibian.sunfile.data.AppPrefs
import com.suibian.sunfile.data.ArchiveEdit
import com.suibian.sunfile.data.ArchiveJobs
import com.suibian.sunfile.data.ArchivePath
import com.suibian.sunfile.data.Archives
import com.suibian.sunfile.data.ConflictPolicy
import com.suibian.sunfile.data.OpLogLine
import com.suibian.sunfile.data.ZipArchive
import com.suibian.sunfile.data.ClipItem
import com.suibian.sunfile.data.FileEntry
import com.suibian.sunfile.data.FileRepo
import com.suibian.sunfile.data.OpenMode
import com.suibian.sunfile.data.PrefsStore
import com.suibian.sunfile.data.RenameExpr
import com.suibian.sunfile.data.Shell
import com.suibian.sunfile.data.SortMode
import com.suibian.sunfile.data.StorageStats
import com.suibian.sunfile.data.Trash
import com.suibian.sunfile.data.TrashItem
import com.suibian.sunfile.ui.WangJiScrollTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

data class ArchiveLocation(val file: File, val prefix: String = "")

data class PaneState(
    val path: String = "",
    val entries: List<FileEntry> = emptyList(),
    val selected: Set<String> = emptySet(),
    val loading: Boolean = false,
    val firstLoad: Boolean = true,
    val error: String? = null,
    /** 目录受限时的说明，列表为空但不算错误 */
    val notice: String? = null,
    val restricted: Boolean = false,
    val back: List<String> = emptyList(),
    val forward: List<String> = emptyList(),
    val token: Int = 0,
    val navDirection: Int = 0,
    /** MT 风格的过滤表达式，空表示不过滤 */
    val filter: String = "",
    /** 过滤前的完整列表，切换过滤条件时不必重新读盘 */
    val allEntries: List<FileEntry> = emptyList(),
    /** Non-null when this pane browses a virtual archive directory. */
    val archive: ArchiveLocation? = null
) {
    // 列表可能上千项，计数只在真正用到时算一次
    val dirCount: Int by lazy { entries.count { it.isDir } }
    val fileCount: Int by lazy { entries.size - dirCount }
    val selectionMode: Boolean get() = selected.isNotEmpty()
    val canBack: Boolean get() = back.isNotEmpty()
    val canForward: Boolean get() = forward.isNotEmpty()
    val canUp: Boolean get() = path.length > 1
    val currentDir: File get() = File(path)
}

data class OpState(
    val title: String,
    val currentFile: String = "",
    val done: Long = 0,
    val total: Long = 0,
    val canCancel: Boolean = false,
    val detail: String = ""
) {
    val progress: Float get() = if (total <= 0) 0f else (done.toFloat() / total).coerceIn(0f, 1f)
}

/**
 * 一次压缩包操作的界面状态：进度条 + 可滚动日志。
 * 解压、打包、添加到压缩包共用，弹窗里直接渲染 [lines]。
 */
data class ArchiveJobState(
    val title: String,
    val destDir: File? = null,
    val policy: ConflictPolicy = ConflictPolicy.OVERWRITE,
    val lines: List<String> = emptyList(),
    val running: Boolean = true,
    val ok: Boolean = true,
    val written: List<File> = emptyList()
)

data class SearchResult(val entry: FileEntry, val relative: String)

enum class SearchMode(val label: String) {
    NAME("名称"),
    CONTENT("内容")
}

data class SearchUiState(
    val root: String = "",
    val query: String = "",
    val running: Boolean = false,
    val scanned: Int = 0,
    val current: String = "",
    val results: List<SearchResult> = emptyList(),
    val contentHits: List<FileRepo.ContentHit> = emptyList(),
    val mode: SearchMode = SearchMode.NAME,
    val finished: Boolean = false,
    val options: FileRepo.SearchOptions = FileRepo.SearchOptions()
)

class FileManagerViewModel(app: Application) : AndroidViewModel(app) {

    val prefsStore = PrefsStore.get(app)

    private val _panes = MutableStateFlow(listOf(PaneState(), PaneState()))
    val panes: StateFlow<List<PaneState>> = _panes

    private val _active = MutableStateFlow(0)
    val active: StateFlow<Int> = _active

    private val _storage = MutableStateFlow<com.suibian.sunfile.data.StorageInfo?>(null)
    val storage: StateFlow<com.suibian.sunfile.data.StorageInfo?> = _storage

    private val _clipboard = MutableStateFlow(ClipItem(emptyList(), false))
    val clipboard: StateFlow<ClipItem> = _clipboard

    private val _busy = MutableStateFlow<OpState?>(null)
    val busy: StateFlow<OpState?> = _busy

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages

    private val _search = MutableStateFlow(SearchUiState())
    val search: StateFlow<SearchUiState> = _search

    private val _updateTick = MutableStateFlow(0)
    val updateTick: StateFlow<Int> = _updateTick

    private var searchJob: Job? = null
    private var busyJob: Job? = null
    private val _archiveJob = MutableStateFlow<ArchiveJobState?>(null)
    /** 会话内的压缩包密码：加密包只需输一次，同一次运行里打开别的目录也不再问 */
    private val archivePasswords = HashMap<String, String>()
    private data class ArchiveListCache(
        val lastModified: Long,
        val length: Long,
        val password: String?,
        val items: List<FileRepo.ZipItem>
    )
    // 同一个大压缩包连续进入多层目录时复用中央目录，避免每一层都重新解析整个包。
    private val archiveListCache = java.util.concurrent.ConcurrentHashMap<String, ArchiveListCache>()
    val archiveJob: StateFlow<ArchiveJobState?> = _archiveJob
    private var lastProgressTs = 0L
    /** 读取压缩包的会话标识：只有最新一次读取才能更新/清理进度条 */
    private var readTokenSeq = 0
    private var activeReadToken = 0
    private var initialized = false

    val isInitialized: Boolean get() = initialized

    fun init() {
        if (initialized) return
        initialized = true
        val cfg = prefsStore.prefs.value
        val fallback = "/storage/emulated/0"
        // 启动路径优先用设置里写死的，其次恢复到上次离开的位置
        val left = cfg.startPathLeft.ifBlank {
            prefsStore.lastPath(0)?.takeIf { it.isNotBlank() } ?: fallback
        }
        val right = cfg.startPathRight.ifBlank {
            prefsStore.lastPath(1)?.takeIf { it.isNotBlank() } ?: fallback
        }
        // 首栏先出，第二栏稍后一点，避免启动瞬间两倍 IO 抢同一个目录；
        // 存储统计单独在后台跑，首帧不等它
        load(0, left, record = false, pushHistory = false)
        viewModelScope.launch {
            kotlinx.coroutines.delay(140)
            load(1, right, record = false, pushHistory = false)
        }
        viewModelScope.launch {
            _storage.value = withContext(Dispatchers.IO) { StorageStats.of(left) }
        }
        // 回收站按设置的保留天数清理；0 表示永不自动清理
        if (cfg.trashEnabled && cfg.trashAutoCleanDays > 0) {
            viewModelScope.launch(Dispatchers.IO) {
                runCatching { Trash.purgeExpired(getApplication(), cfg.trashAutoCleanDays) }
            }
        }
    }

    val activePaneState: PaneState get() = _panes.value[_active.value]

    fun pane(index: Int): PaneState = _panes.value[index]

    fun setActive(index: Int) {
        if (index in 0..1 && index != _active.value) {
            _active.value = index
            // 存储统计要遍历分区，放到后台算，避免切栏时卡一下
            val path = _panes.value[index].path
            if (path.isNotEmpty()) {
                viewModelScope.launch {
                    val info = withContext(Dispatchers.IO) { StorageStats.of(path) }
                    if (_active.value == index) _storage.value = info
                }
            }
        }
    }

    private fun mutate(index: Int, block: (PaneState) -> PaneState) {
        _panes.value = _panes.value.mapIndexed { i, p -> if (i == index) block(p) else p }
    }

    // ---------------- 导航 ----------------

    fun navigate(path: String, pushHistory: Boolean = true) {
        load(_active.value, path, record = true, pushHistory = pushHistory)
    }

    fun open(index: Int, path: String) = load(index, path, record = true, pushHistory = true)

    fun openInActive(index: Int, path: String) {
        setActive(index)
        load(index, path, record = true, pushHistory = true)
    }

    private fun load(
        index: Int,
        path: String,
        record: Boolean,
        pushHistory: Boolean,
        selectAfter: Set<String>? = null,
        direction: Int = 0
    ) {
        val dir = File(path)
        // 目标路径落在某个压缩包里面 → 进包内目录。判定依据是「包文件 + 包内相对路径」
        // 拼出的真实路径，而不是路径里藏 zip:// 标记。
        val archive = archiveOwning(path)
        if (archive != null) {
            loadArchive(index, archive, path, pushHistory, selectAfter, direction)
            return
        }
        mutate(index) {
            it.copy(loading = true, error = null, notice = null, selected = emptySet(), firstLoad = it.entries.isEmpty(), archive = null)
        }
        viewModelScope.launch {
            val cfg = prefsStore.prefs.value
            val result = withContext(Dispatchers.IO) {
                runCatching { FileRepo.listDetailed(dir, cfg.showHidden, cfg.sort) }
            }
            result.onSuccess { listing ->
                if (record) {
                    prefsStore.saveLastPath(index, dir.absolutePath)
                    prefsStore.pushRecent(dir.absolutePath)
                }
                if (dir.absolutePath == _panes.value[_active.value].path || index == _active.value) {
                    _storage.value = withContext(Dispatchers.IO) { StorageStats.of(dir.absolutePath) }
                }
                mutate(index) {
                    val spec = com.suibian.sunfile.data.Query.parse(it.filter)
                    it.copy(
                        path = dir.absolutePath,
                        allEntries = listing.entries,
                        entries = if (spec.isActive) {
                            listing.entries.filter { e -> com.suibian.sunfile.data.Query.matches(spec, e.name) }
                        } else listing.entries,
                        loading = false,
                        firstLoad = false,
                        error = null,
                        notice = listing.message,
                        restricted = listing.restricted,
                        token = it.token + 1,
                        navDirection = direction,
                        back = if (pushHistory && it.path.isNotEmpty() && it.path != dir.absolutePath) {
                            (it.back + it.path).takeLast(50)
                        } else it.back,
                        forward = if (pushHistory) emptyList() else it.forward,
                        selected = selectAfter ?: emptySet()
                    )
                }
            }.onFailure { e ->
                val msg = e.message ?: "无法打开目录"
                mutate(index) {
                    it.copy(
                        loading = false,
                        firstLoad = false,
                        error = msg,
                        restricted = true,
                        path = if (it.path.isEmpty()) dir.absolutePath else it.path
                    )
                }
                _messages.tryEmit(msg)
            }
        }
    }

    /** 这一栏正在浏览的包；不在包里返回 null */
    fun archiveOfPane(index: Int = _active.value): File? = _panes.value[index].archive?.file

    /**
     * 从一条真实路径反推它属于哪个已打开的压缩包。
     *
     * 只在当前栏已经在包里、且路径就在这个包下面时才算是包内路径 ——
     * 这样本地目录里恰好有个叫 `a.zip/xxx` 的普通文件夹也不会被误判。
     */
    private fun archiveOwning(path: String): File? =
        _panes.value.firstNotNullOfOrNull { pane ->
            val file = pane.archive?.file ?: return@firstNotNullOfOrNull null
            file.takeIf { ArchivePath.insideOf(it, path) != null }
        }

    private fun archiveItems(
        file: File,
        password: String?,
        onProgress: (Long, Long) -> Unit = { _, _ -> }
    ): List<FileRepo.ZipItem> {
        val key = file.absolutePath
        val stamp = file.lastModified()
        val length = file.length()
        val cached = archiveListCache[key]
        if (cached != null && cached.lastModified == stamp && cached.length == length && cached.password == password) {
            return cached.items
        }
        val items = FileRepo.archiveEntries(file, password, onProgress)
        if (archiveListCache.size > 12) archiveListCache.clear()
        archiveListCache[key] = ArchiveListCache(stamp, length, password, items)
        return items
    }

    private fun invalidateArchiveCache(file: File) {
        archiveListCache.remove(file.absolutePath)
    }

    private fun loadArchive(
        index: Int,
        archiveFile: File,
        path: String,
        pushHistory: Boolean,
        selectAfter: Set<String>?,
        direction: Int
    ) {
        // 包内相对路径：真实路径减去包文件路径（空 = 包根目录）
        val prefix = ArchivePath.insideOf(archiveFile, path) ?: ""
        // 进入新目录时先清空旧列表：否则在读取完成前，界面显示的还是上一层的内容，
        // 点目录看起来像「没反应」；读失败时更会一直停在上层。
        // 只有同一条路径的刷新才保留现有项，避免刷新时闪一下空列表。
        mutate(index) {
            val sameDir = it.path == path
            it.copy(
                loading = true, error = null, notice = null, selected = emptySet(),
                firstLoad = it.entries.isEmpty(),
                entries = if (sameDir) it.entries else emptyList(),
                allEntries = if (sameDir) it.allEntries else emptyList()
            )
        }
        // 读取压缩包时在底部显示进度：大包 / .tgz / rar 这类要解流才能列出内容，
        // 不显示进度会让人以为界面卡死。用递增的 token 标识本次读取，
        // 只有仍是这次读取时才更新/清理，避免覆盖用户刚触发的其它操作进度。
        val readToken = ++readTokenSeq
        activeReadToken = readToken
        _busy.value = OpState("正在读取压缩包…", path, 0, 0)
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val all = archiveItems(archiveFile, archivePasswords[archiveFile.absolutePath]) { done, total ->
                        if (activeReadToken == readToken) {
                            _busy.value = OpState("正在读取压缩包…", path, done, total)
                        }
                    }
                    val children = LinkedHashMap<String, FileEntry>()
                    val base = if (prefix.isEmpty()) "" else "$prefix/"
                    val normalizedBase = base.trimStart('/')
                    // all 已经是刚解析出的条目，直接从它判断加密状态，避免再调用 meta() 重读整个包
                    val writable = Archives.kindOf(archiveFile) == Archives.Kind.ZIP &&
                        all.none { it.encrypted } && archiveFile.canWrite() &&
                        archiveFile.parentFile?.canWrite() != false
                    for (item in all) {
                        val name = item.name.replace('\\', '/').trimStart('/')
                        // normalizedBase always ends with '/', so startsWith already enforces a component boundary.
                        if (!name.startsWith(normalizedBase)) continue
                        val rest = name.removePrefix(normalizedBase).trimStart('/').trimEnd('/')
                        if (rest.isEmpty()) continue
                        val childName = rest.substringBefore('/')
                        val dir = rest.contains('/') || item.isDir
                        // 真实路径：压缩包文件路径 + 包内相对路径（目录带上结尾斜杠便于区分）
                        val childInner = base + childName + if (dir) "/" else ""
                        val real = File(ArchivePath.entryPath(archiveFile, childInner))
                        val old = children[childName]
                        if (old == null || dir) children[childName] = FileEntry(
                            file = real, name = childName, isDir = dir,
                            size = if (dir) 0 else item.size, lastModified = item.time,
                            isHidden = childName.startsWith('.'), canRead = true,
                            canWrite = writable, encrypted = item.encrypted
                        )
                    }
                    FileRepo.sort(children.values.toList(), prefsStore.prefs.value.sort)
                }
            }
            if (activeReadToken == readToken) _busy.value = null
            result.onSuccess { listing ->
                mutate(index) {
                    val spec = com.suibian.sunfile.data.Query.parse(it.filter)
                    it.copy(
                        path = path, entries = if (spec.isActive) listing.filter { e -> com.suibian.sunfile.data.Query.matches(spec, e.name) } else listing,
                        allEntries = listing, loading = false, firstLoad = false, error = null,
                        notice = null, restricted = false, token = it.token + 1, navDirection = direction,
                        back = if (pushHistory && it.path.isNotEmpty() && it.path != path) (it.back + it.path).takeLast(50) else it.back,
                        forward = if (pushHistory) emptyList() else it.forward, selected = selectAfter ?: emptySet(),
                        archive = ArchiveLocation(archiveFile, prefix)
                    )
                }
            }.onFailure { e ->
                if (activeReadToken == readToken) _busy.value = null
                // 读失败时把原因说出来，并把路径留在目标上 —— 停在上层目录会让用户以为点击没生效
                val msg = e.message ?: "无法读取压缩包"
                mutate(index) {
                    it.copy(
                        loading = false, firstLoad = false, error = msg, restricted = true,
                        path = path, archive = ArchiveLocation(archiveFile, prefix)
                    )
                }
                _messages.tryEmit(msg)
            }
        }
    }

    fun openArchive(file: File, index: Int = _active.value) {
        loadArchive(index, file, file.absolutePath, pushHistory = true, selectAfter = null, direction = 0)
    }

    /**
     * 记下用户输入的压缩包密码。
     *
     * 已经在浏览这个包的栏会立刻重读；还没打开过的包只记下密码，
     * 紧接着的 openArchive 会带着它去列条目。
     */
    fun setArchivePassword(file: File, password: String, refresh: Boolean = true) {
        invalidateArchiveCache(file)
        archivePasswords[file.absolutePath] = password
        if (!refresh) return
        val paneIndex = _panes.value.indexOfFirst { it.archive?.file?.absolutePath == file.absolutePath }
        if (paneIndex >= 0) refreshPane(paneIndex)
    }

    fun archivePasswordOf(file: File): String? = archivePasswords[file.absolutePath]

    /** 按当前会话密码预览包内文件；将密码缺失明确报给 UI，让它弹出密码框。 */
    suspend fun readArchiveEntryForPreview(file: File, entry: String, destDir: File): File = withContext(Dispatchers.IO) {
        val password = archivePasswords[file.absolutePath]
        try {
            Archives.extractEntry(file, entry, destDir, password)
        } catch (e: Exception) {
            if (Archives.needsPassword(file) || Archives.isPasswordError(e)) {
                throw ArchivePasswordRequired(file, e)
            }
            throw e
        }
    }

    /** VM 到 UI 的轻量提示类型（不是一个新的压缩包路径格式）。 */
    class ArchivePasswordRequired(val archive: File, cause: Throwable? = null) :
        IOException("压缩包需要密码：${archive.name}", cause)

    fun goBack(index: Int = _active.value) {
        val p = _panes.value[index]
        val prev = p.back.lastOrNull() ?: return
        mutate(index) { it.copy(back = it.back.dropLast(1), forward = (listOf(it.path) + it.forward).take(50)) }
        load(index, prev, record = true, pushHistory = false, direction = -1)
    }

    fun goForward(index: Int = _active.value) {
        val p = _panes.value[index]
        val next = p.forward.firstOrNull() ?: return
        mutate(index) { it.copy(forward = it.forward.drop(1), back = (it.back + it.path).takeLast(50)) }
        load(index, next, record = true, pushHistory = false, direction = 1)
    }

    fun goUp(index: Int = _active.value) {
        val p = _panes.value[index]
        val archive = p.archive
        if (archive != null) {
            // 包内目录：先退到上一层。已经在包的根目录时，退到压缩包所在的本地目录，
            // 和普通文件夹的「上一级」手感一致。
            val target = if (archive.prefix.isEmpty()) {
                // 已经在包根目录：退到压缩包所在的本地目录
                archive.file.parentFile?.absolutePath ?: return
            } else {
                ArchivePath.entryPath(archive.file, ArchivePath.parentOf(archive.prefix))
            }
            load(index, target, record = true, pushHistory = true, direction = -1)
            return
        }
        val parent = File(p.path).parentFile ?: return
        load(index, parent.absolutePath, record = true, pushHistory = true, direction = -1)
    }

    fun refreshPane(index: Int) {
        val p = _panes.value[index]
        if (p.path.isNotEmpty()) load(index, p.path, record = false, pushHistory = false)
    }

    fun refresh() {
        val p = _panes.value[_active.value]
        if (p.path.isNotEmpty()) load(_active.value, p.path, record = false, pushHistory = false)
    }

    fun refreshAll() {
        for (i in 0..1) {
            val p = _panes.value[i]
            if (p.path.isNotEmpty()) load(i, p.path, record = false, pushHistory = false)
        }
        val path = _panes.value[_active.value].path
        if (path.isNotEmpty()) {
            viewModelScope.launch {
                _storage.value = withContext(Dispatchers.IO) { StorageStats.of(path) }
            }
        }
    }

    /**
     * 交换两个窗口：交换路径与历史，然后各自重新枚举。
     * 之前的实现只换了对象，两栏本来就在同一目录时看不出任何变化，
     * 现在会强制刷新，列表、计数、滚动位置都跟着换过去。
     */
    fun swapPanes() {
        val list = _panes.value
        if (list.size < 2) return
        val a = list[0]
        val b = list[1]
        _panes.value = listOf(
            b.copy(selected = emptySet()),
            a.copy(selected = emptySet())
        )
        for (i in 0..1) {
            val p = _panes.value[i]
            if (p.path.isNotEmpty()) load(i, p.path, record = false, pushHistory = false)
        }
        val path = _panes.value[_active.value].path
        if (path.isNotEmpty()) {
            viewModelScope.launch {
                _storage.value = withContext(Dispatchers.IO) { StorageStats.of(path) }
            }
        }
        _messages.tryEmit("已交换两栏")
    }

    /** 把当前栏的目录同步给另一栏，让两边显示同一位置 */
    fun syncPanes() {
        val src = _panes.value[_active.value]
        val dst = 1 - _active.value
        if (src.path.isEmpty()) return
        if (_panes.value[dst].path == src.path) {
            _messages.tryEmit("两栏已在同一目录")
            return
        }
        load(dst, src.path, record = true, pushHistory = true)
        _messages.tryEmit("已同步到另一栏")
    }

    // ---------------- 选择 ----------------

    fun toggleSelect(entry: FileEntry, index: Int = _active.value) {
        mutate(index) { p ->
            val set = p.selected.toMutableSet()
            if (!set.add(entry.path)) set.remove(entry.path)
            p.copy(selected = set)
        }
    }

    fun selectOnly(entry: FileEntry, index: Int = _active.value) {
        mutate(index) { it.copy(selected = setOf(entry.path)) }
    }

    /** 按路径批量选中（解压/添加完成后高亮新条目用） */
    fun selectOnly(paths: Collection<String>, index: Int = _active.value) {
        mutate(index) { it.copy(selected = paths.toSet()) }
    }

    fun selectAll(index: Int = _active.value) {
        mutate(index) { it.copy(selected = it.entries.map { e -> e.path }.toSet()) }
    }

    fun invertSelection(index: Int = _active.value) {
        mutate(index) { p ->
            val all = p.entries.map { it.path }.toSet()
            p.copy(selected = all - p.selected)
        }
    }

    fun clearSelection(index: Int = _active.value) {
        mutate(index) { it.copy(selected = emptySet()) }
    }

    /** 与 MT 的「类选」一致：按当前选中项的类型选中同目录下所有同类文件 */
    fun selectSimilar(index: Int = _active.value) {
        val pane = _panes.value[index]
        val base = pane.selected.firstOrNull()
            ?.let { path -> pane.entries.firstOrNull { it.path == path } }
            ?: run {
                _messages.tryEmit("先选中一个文件")
                return
            }
        val ext = base.file.extension.lowercase()
        val picked = pane.entries.filter { e ->
            when {
                base.isDir -> e.isDir
                ext.isEmpty() -> !e.isDir && e.file.extension.isEmpty()
                else -> !e.isDir && e.file.extension.equals(ext, true)
            }
        }.map { it.path }.toSet()
        mutate(index) { it.copy(selected = picked) }
        _messages.tryEmit("已选中 ${picked.size} 个${if (ext.isEmpty()) "同类项" else " .$ext"}")
    }

    /** 滑动多选：从 anchor 到当前行整段选中 */
    /**
     * 拖动刷选。
     *
     * [deselect] 为 true 时是「反向刷」：从已经选中的行开始拖，划过的地方取消选择。
     * 选了一堆又发现多选了，不必一个个点 —— 这是桌面文件管理器里人人都有的手势。
     */
    fun selectRange(
        anchor: Int,
        to: Int,
        index: Int = _active.value,
        deselect: Boolean = false
    ) {
        val pane = _panes.value[index]
        if (pane.entries.isEmpty()) return
        val a = anchor.coerceIn(0, pane.entries.lastIndex)
        val b = to.coerceIn(0, pane.entries.lastIndex)
        val lo = minOf(a, b)
        val hi = maxOf(a, b)
        mutate(index) { p ->
            val range = p.entries.subList(lo, hi + 1).map { it.path }
            p.copy(
                selected = if (deselect) p.selected - range.toSet() else p.selected + range
            )
        }
    }

    fun selectAt(pos: Int, index: Int = _active.value) {
        val pane = _panes.value[index]
        val entry = pane.entries.getOrNull(pos) ?: return
        mutate(index) { p -> p.copy(selected = p.selected + entry.path) }
    }

    fun isSelected(path: String, index: Int = _active.value): Boolean =
        _panes.value[index].selected.contains(path)

    // ---------------- 过滤 ----------------

    fun setFilter(raw: String, index: Int = _active.value) {
        mutate(index) { p ->
            val spec = com.suibian.sunfile.data.Query.parse(raw)
            p.copy(
                filter = raw,
                entries = if (spec.isActive) {
                    p.allEntries.filter { e -> com.suibian.sunfile.data.Query.matches(spec, e.name) }
                } else p.allEntries,
                selected = emptySet(),
                token = p.token + 1
            )
        }
        if (raw.isNotBlank()) {
            _messages.tryEmit("已过滤：${_panes.value[index].entries.size} 项")
        }
    }

    fun clearFilter(index: Int = _active.value) = setFilter("", index)

    // ---------------- 剪贴板与批量操作 ----------------

    fun setClipboard(cut: Boolean) {
        val p = activePaneState
        if (p.selected.isEmpty()) {
            _messages.tryEmit("请先选择文件")
            return
        }
        _clipboard.value = ClipItem(p.selected.toList(), cut)
        mutate(_active.value) { it.copy(selected = emptySet()) }
        _messages.tryEmit("已${if (cut) "剪切" else "复制"} ${p.selected.size} 项，切换窗口后粘贴")
    }

    fun clearClipboard() {
        _clipboard.value = ClipItem(emptyList(), false)
    }

    private data class ArchiveUri(val file: File, val entry: String)

    /**
     * 判断一条路径是不是包内条目，并取出它属于哪个包。
     *
     * 现在包内条目的路径就是「包文件路径/包内路径」，所以从路径本身就能反推：
     * 从最深一级父目录往上找，第一个存在的压缩包就是它的归属。
     * 这样即使这一栏已经离开压缩包，剪贴板里存下来的条目也照样能认出来。
     */
    private fun archiveUri(path: String): ArchiveUri? {
        var probe = File(path).parentFile
        var guard = 0
        while (probe != null && guard < 32) {
            guard++
            if (probe.isFile && Archives.supported(probe)) {
                val inner = ArchivePath.insideOf(probe, path)
                if (!inner.isNullOrEmpty()) return ArchiveUri(probe, inner)
            }
            probe = probe.parentFile
        }
        return null
    }

    private fun archiveEntriesFor(uri: ArchiveUri): List<String> {
        val all = archiveItems(uri.file, archivePasswords[uri.file.absolutePath])
        val prefix = uri.entry.trimEnd('/').let { if (it.isEmpty()) "" else "$it/" }
        return all.asSequence().filter { item ->
            val n = item.name.replace('\\', '/').trimStart('/')
            n == uri.entry || (prefix.isNotEmpty() && n.startsWith(prefix))
        }.map { it.name }.toList()
    }

    /**
     * 把包内一个条目（文件或目录）提取到 [destDir]。
     *
     * 选中深层目录（例如 `iapp/mm/wj`）时只保留它自己这一层：去掉上层
     * `iapp/mm`，目标里得到 `wj/...`，而不是把整条父目录一起搬过去。
     */
    private fun extractVirtual(path: String, destDir: File): Int {
        val uri = archiveUri(path) ?: return 0
        val names = archiveEntriesFor(uri)
        if (names.isEmpty()) return 0
        val parent = uri.entry.substringBeforeLast('/', "")
        if (Archives.kindOf(uri.file) == Archives.Kind.ZIP) {
            return ZipArchive.extract(
                uri.file, listOf(uri.entry), destDir,
                onProgress = { p -> report(p.currentFile, p.done.toLong(), p.total.toLong()) },
                stripPrefix = parent
            ).size
        }
        var count = 0
        val files = names.filterNot { it.endsWith('/') }
        files.forEachIndexed { index, name ->
            Archives.extractEntry(uri.file, name, destDir)
            count++
            report(name, (index + 1).toLong(), files.size.toLong())
        }
        return count
    }

    /** 刷新压缩包栏当前目录，并把刚写出的条目选中、滚动高亮（选中项带进重读结果，避免被清空）。 */
    private fun refreshArchiveReveal(index: Int, names: List<String>) {
        val p = _panes.value[index]
        val location = p.archive ?: return
        val archive = location.file
        val prefix = location.prefix.trim('/')
        val keys = names
            .map { ArchivePath.entryPath(archive, ArchivePath.childOf(prefix, it)) }
            .toSet()
        load(index, p.path, record = false, pushHistory = false, selectAfter = keys)
        WangJiScrollTarget.to(keys.firstOrNull())
    }

    fun paste() {
        val clip = _clipboard.value
        if (clip.paths.isEmpty() || _busy.value != null) return
        val destIndex = _active.value
        val pane = _panes.value[destIndex]
        val destArchive = pane.archive
        val destDir = if (destArchive == null) pane.currentDir else null
        if (destArchive == null && destDir?.isDirectory != true) {
            _messages.tryEmit("目标不是有效目录")
            return
        }
        viewModelScope.launch {
            _busy.value = OpState(if (clip.cut) "正在移动…" else "正在复制…", "", 0, clip.paths.size.toLong())
            val (fail, changed) = withContext(Dispatchers.IO) {
                var err: String? = null
                var changed = false
                if (destArchive != null) {
                    try {
                        if (clip.cut) throw IOException("写入压缩包不支持移动，请使用复制")
                        if (Archives.kindOf(destArchive.file) != Archives.Kind.ZIP) throw IOException("仅支持写入 ZIP 压缩包")
                        if (!ZipArchive.meta(destArchive.file).writable) throw IOException("目标 ZIP 压缩包不可写或已加密")
                        val temp = File(getApplication<Application>().cacheDir, "sun-paste-${System.nanoTime()}")
                        if (!temp.mkdirs()) throw IOException("无法创建临时目录")
                        try {
                            for (path in clip.paths) {
                                val srcUri = archiveUri(path)
                                if (srcUri != null && srcUri.file.canonicalFile == destArchive.file.canonicalFile) {
                                    throw IOException("不能把压缩包内条目复制回同一个压缩包")
                                }
                                if (srcUri == null) {
                                    val src = File(path)
                                    if (src.canonicalFile == destArchive.file.canonicalFile) throw IOException("不能把压缩包复制到自身")
                                    if (!src.exists()) continue
                                    FileRepo.copy(src, temp, prefsStore.prefs.value.keepFileTime) { n, d, t -> report(n, d, t) }
                                } else if (extractVirtual(path, temp) == 0) {
                                    throw IOException("压缩包条目为空或无法读取")
                                }
                            }
                            val sources = temp.listFiles()?.toList().orEmpty()
                            if (sources.isEmpty()) throw IOException("没有可添加的文件")
                            val added = ArchiveEdit.zipAdd(
                                destArchive.file, sources, destArchive.prefix, prefsStore.prefs.value.archiveBackup,
                                onProgress = { name, done, total -> report(name, done, total) }
                            )
                            if (added == 0) throw IOException("无法添加到压缩包")
                            invalidateArchiveCache(destArchive.file)
                            changed = true
                        } finally {
                            FileRepo.delete(temp)
                        }
                    } catch (e: Exception) {
                        err = e.message ?: "操作失败"
                    }
                } else {
                    val targetDir = destDir ?: throw IOException("目标不是有效目录")
                    for (path in clip.paths) {
                        val srcUri = archiveUri(path)
                        try {
                            if (srcUri != null) {
                                if (extractVirtual(path, targetDir) == 0) throw IOException("压缩包条目为空或无法读取")
                                changed = true
                            } else {
                                val src = File(path)
                                if (!src.exists()) continue
                                if (src.isDirectory && FileRepo.isInside(src, targetDir)) throw IOException("不能把文件夹复制到自身内部")
                                if (clip.cut) FileRepo.move(src, targetDir) { n, d, t -> report(n, d, t) }
                                else FileRepo.copy(src, targetDir, prefsStore.prefs.value.keepFileTime) { n, d, t -> report(n, d, t) }
                                changed = true
                            }
                        } catch (e: Exception) {
                            err = e.message ?: "操作失败"
                            break
                        }
                    }
                }
                err to changed
            }
            _busy.value = null
            if (clip.cut && changed) _clipboard.value = ClipItem(emptyList(), false)
            if (fail == null && changed && destArchive != null) {
                refreshArchiveReveal(destIndex, clip.paths.map { File(it).name })
            } else {
                refreshAll()
                if (fail == null && changed && destDir != null) {
                    val names = clip.paths.map { archiveUri(it)?.entry?.substringAfterLast('/') ?: File(it).name }
                    val hits = names.map { File(destDir, it) }.filter { it.exists() }.map { it.absolutePath }
                    if (hits.isNotEmpty()) {
                        mutate(destIndex) { it.copy(selected = hits.toSet()) }
                        WangJiScrollTarget.to(hits.first())
                    }
                }
            }
            _messages.tryEmit(fail ?: if (clip.cut) "移动完成" else "复制完成")
        }
    }

    /**
     * 直接复制 / 移动到另一栏（MT 的双窗口操作）：
     * 不用先剪切再粘贴，长按菜单一次完成。
     */
    fun copyToOtherPane(paths: List<String> = activePaneState.selected.toList()) = transfer(paths, false)

    fun moveToOtherPane(paths: List<String> = activePaneState.selected.toList()) = transfer(paths, true)

    private fun transfer(paths: List<String>, cut: Boolean) {
        if (paths.isEmpty() || _busy.value != null) return
        val destIndex = 1 - _active.value
        val destPane = _panes.value[destIndex]
        val destArchive = destPane.archive
        val destDir = destPane.currentDir
        if (destArchive == null && !destDir.isDirectory) {
            _messages.tryEmit("另一栏不是有效目录")
            return
        }
        viewModelScope.launch {
            _busy.value = OpState(if (cut) "正在移动到另一栏…" else "正在复制到另一栏…", "", 0, paths.size.toLong())
            val fail = withContext(Dispatchers.IO) {
                var err: String? = null
                if (destArchive != null) {
                    try {
                        if (cut) throw IOException("写入压缩包不支持移动，请使用复制")
                        if (Archives.kindOf(destArchive.file) != Archives.Kind.ZIP) throw IOException("仅支持写入 ZIP 压缩包")
                        if (!ZipArchive.meta(destArchive.file).writable) throw IOException("目标 ZIP 压缩包不可写或已加密")
                        val temp = File(getApplication<Application>().cacheDir, "sun-transfer-${System.nanoTime()}")
                        if (!temp.mkdirs()) throw IOException("无法创建临时目录")
                        try {
                            for (path in paths) {
                                val srcUri = archiveUri(path)
                                if (srcUri != null) {
                                    if (srcUri.file.canonicalFile == destArchive.file.canonicalFile) throw IOException("不能把压缩包内条目复制回同一个压缩包")
                                    if (extractVirtual(path, temp) == 0) throw IOException("压缩包条目为空或无法读取")
                                } else {
                                    val src = File(path)
                                    if (src.canonicalFile == destArchive.file.canonicalFile) throw IOException("不能把压缩包复制到自身")
                                    if (!src.exists()) continue
                                    FileRepo.copy(src, temp, prefsStore.prefs.value.keepFileTime) { n, d, t -> report(n, d, t) }
                                }
                            }
                            val sources = temp.listFiles()?.toList().orEmpty()
                            if (sources.isEmpty()) throw IOException("没有可添加的文件")
                            val added = ArchiveEdit.zipAdd(
                                destArchive.file, sources, destArchive.prefix, prefsStore.prefs.value.archiveBackup,
                                onProgress = { name, done, total -> report(name, done, total) }
                            )
                            if (added == 0) throw IOException("无法添加到压缩包")
                            invalidateArchiveCache(destArchive.file)
                        } finally {
                            FileRepo.delete(temp)
                        }
                    } catch (e: Exception) {
                        err = e.message ?: "操作失败"
                    }
                } else {
                    for (path in paths) {
                        val srcUri = archiveUri(path)
                        try {
                            if (srcUri != null) {
                                if (cut) throw IOException("压缩包内条目不支持移动，请使用复制")
                                if (extractVirtual(path, destDir) == 0) throw IOException("压缩包条目为空或无法读取")
                            } else {
                                val src = File(path)
                                if (!src.exists()) continue
                                if (src.isDirectory && FileRepo.isInside(src, destDir)) throw IOException("不能把文件夹放到自身内部")
                                if (src.parentFile?.absolutePath == destDir.absolutePath) throw IOException("源目录与目标目录相同")
                                if (cut) FileRepo.move(src, destDir) { n, d, t -> report(n, d, t) }
                                else FileRepo.copy(src, destDir, prefsStore.prefs.value.keepFileTime) { n, d, t -> report(n, d, t) }
                            }
                        } catch (e: Exception) {
                            err = e.message ?: "操作失败"
                            break
                        }
                    }
                }
                err
            }
            _busy.value = null
            mutate(_active.value) { it.copy(selected = emptySet()) }
            val destName = (destArchive?.file?.name ?: destDir.name).ifEmpty { "/" }
            if (fail == null && destArchive != null) {
                refreshArchiveReveal(destIndex, paths.map { File(it).name })
            } else {
                refreshAll()
                if (fail == null && destArchive == null) {
                    val names = paths.map { archiveUri(it)?.entry?.substringAfterLast('/') ?: File(it).name }
                    val hits = names.map { File(destDir, it) }.filter { it.exists() }.map { it.absolutePath }
                    if (hits.isNotEmpty()) {
                        setActive(destIndex)
                        mutate(destIndex) { it.copy(selected = hits.toSet()) }
                        WangJiScrollTarget.to(hits.first())
                    }
                }
            }
            _messages.tryEmit(fail ?: if (cut) "已移动到 $destName" else "已复制到 $destName")
        }
    }

    private fun report(name: String, done: Long, total: Long) {
        val now = System.currentTimeMillis()
        if (now - lastProgressTs < 80 && done < total) return
        lastProgressTs = now
        _busy.value = _busy.value?.copy(currentFile = name, done = done, total = total)
    }

    fun deleteSelected() {
        deletePaths(activePaneState.selected.toList())
    }

    fun deletePaths(paths: List<String>, trash: Boolean = true, onDone: () -> Unit = {}) {
        if (paths.isEmpty() || _busy.value != null) return
        val ctx = getApplication<android.app.Application>()
        // 回收站关掉之后，删除就是真的删除，不再偷偷留一份
        val useTrash = trash && prefsStore.prefs.value.trashEnabled
        viewModelScope.launch {
            _busy.value = OpState(if (useTrash) "正在移到回收站…" else "正在删除…", "", 0, paths.size.toLong())
            val fail = withContext(Dispatchers.IO) {
                var err: String? = null
                for ((i, path) in paths.withIndex()) {
                    val r = if (useTrash) Trash.move(ctx, File(path))
                    else runCatching { FileRepo.delete(File(path)) }.exceptionOrNull()?.message
                    if (r != null) {
                        err = r
                        break
                    }
                    _busy.value = _busy.value?.copy(currentFile = File(path).name, done = i + 1L)
                }
                err
            }
            _busy.value = null
            mutate(_active.value) { it.copy(selected = emptySet()) }
            refreshAll()
            onDone()
            _messages.tryEmit(fail ?: if (useTrash) "已移到回收站（${paths.size} 项）" else "已删除 ${paths.size} 项")
        }
    }

    fun deletePath(path: String, trash: Boolean = true, onDone: () -> Unit = {}) {
        val useTrash = trash && prefsStore.prefs.value.trashEnabled
        val ctx = getApplication<android.app.Application>()
        viewModelScope.launch {
            val err = withContext(Dispatchers.IO) {
                if (useTrash) Trash.move(ctx, File(path))
                else runCatching { FileRepo.delete(File(path)) }.exceptionOrNull()?.message
            }
            refreshAll()
            onDone()
            _messages.tryEmit(err ?: if (useTrash) "已移到回收站" else "已删除")
        }
    }

    // ---------------- 回收站 ----------------

    fun trashItems(): List<TrashItem> = Trash.list(getApplication())

    fun restoreTrash(item: TrashItem, onDone: () -> Unit = {}) {
        val ctx = getApplication<android.app.Application>()
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) { Trash.restore(ctx, item) }
            refreshAll()
            onDone()
            _messages.tryEmit(if (ok) "已还原到 ${item.origPath}" else "还原失败")
        }
    }

    fun purgeTrash(item: TrashItem, onDone: () -> Unit = {}) {
        val ctx = getApplication<android.app.Application>()
        viewModelScope.launch {
            withContext(Dispatchers.IO) { Trash.purge(ctx, item) }
            onDone()
            _messages.tryEmit("已彻底删除")
        }
    }

    fun emptyTrash(onDone: () -> Unit = {}) {
        val ctx = getApplication<android.app.Application>()
        viewModelScope.launch {
            withContext(Dispatchers.IO) { Trash.empty(ctx) }
            onDone()
            _messages.tryEmit("回收站已清空")
        }
    }

    fun rename(path: String, newName: String, onDone: () -> Unit = {}) {
        // 压缩包内条目改名要改包内路径，不能当成本地文件重命名
        val archived = archiveUri(path)
        if (archived != null) {
            viewModelScope.launch {
                val oldName = archived.entry
                val parent = ArchivePath.parentOf(oldName)
                val target = ArchivePath.childOf(parent, newName.trim().trimEnd('/'))
                val backup = prefsStore.prefs.value.archiveBackup
                val ok = withContext(Dispatchers.IO) {
                    runCatching { ArchiveEdit.zipRename(archived.file, oldName, target, backup) }.getOrDefault(false)
                }
                refreshAll()
                onDone()
                _messages.tryEmit(if (ok) "重命名成功" else "重命名失败，检查名称是否重复")
            }
            return
        }
        viewModelScope.launch {
            val err = withContext(Dispatchers.IO) {
                runCatching { FileRepo.rename(File(path), newName) }.exceptionOrNull()?.message
            }
            refreshAll()
            onDone()
            _messages.tryEmit(err ?: "重命名成功")
        }
    }

    /** 批量重命名：对名称做查找替换 */
    fun renameBatch(paths: List<String>, find: String, replace: String, onDone: (Int) -> Unit = {}) {
        if (paths.isEmpty() || find.isEmpty() || _busy.value != null) return
        viewModelScope.launch {
            _busy.value = OpState("正在重命名…", "", 0, paths.size.toLong())
            val result = withContext(Dispatchers.IO) {
                var ok = 0
                var err: String? = null
                for ((i, p) in paths.withIndex()) {
                    val f = File(p)
                    val newName = f.name.replace(find, replace)
                    if (newName != f.name && newName.isNotBlank() && !newName.contains("/")) {
                        runCatching { FileRepo.rename(f, newName) }
                            .onSuccess { ok++ }
                            .onFailure { err = it.message }
                    }
                    _busy.value = OpState("正在重命名…", f.name, i + 1L, paths.size.toLong())
                }
                ok to err
            }
            _busy.value = null
            mutate(_active.value) { it.copy(selected = emptySet()) }
            refreshAll()
            onDone(result.first)
            _messages.tryEmit(result.second ?: "已重命名 ${result.first} 项")
        }
    }

    /** 按 MT 表达式批量重命名，{P}{S}{1}{z1}{T:yyyyMMdd}{AP}… */
    fun renameWithExpr(paths: List<String>, expr: String, onDone: (Int, Int) -> Unit = { _, _ -> }) {
        if (paths.isEmpty() || _busy.value != null) return
        val pm = getApplication<Application>().packageManager
        viewModelScope.launch {
            _busy.value = OpState("正在重命名…", "", 0, paths.size.toLong())
            val result = withContext(Dispatchers.IO) {
                val items = paths.map { p ->
                    val f = File(p)
                    RenameExpr.Item(
                        name = f.name,
                        lastModified = f.lastModified(),
                        meta = if (f.extension.equals("apk", true)) apkMeta(pm, f) else null
                    )
                }
                var ok = 0
                var failed = 0
                var lastError: String? = null
                for ((i, p) in paths.withIndex()) {
                    val f = File(p)
                    val raw = RenameExpr.render(expr, items[i], i)
                    val name = RenameExpr.sanitize(raw)
                    if (name.isEmpty() || name == f.name) {
                        _busy.value = OpState("正在重命名…", f.name, i + 1L, paths.size.toLong())
                        continue
                    }
                    val parent = f.parentFile
                    val target = when {
                        parent == null -> null
                        File(parent, name).exists() -> FileRepo.uniqueTarget(parent, name)
                        else -> File(parent, name)
                    }
                    if (target == null) {
                        failed++
                        continue
                    }
                    runCatching { FileRepo.rename(f, target.name) }
                        .onSuccess { ok++ }
                        .onFailure {
                            failed++
                            lastError = it.message
                        }
                    _busy.value = OpState("正在重命名…", f.name, i + 1L, paths.size.toLong())
                }
                Triple(ok, failed, lastError)
            }
            _busy.value = null
            mutate(_active.value) { it.copy(selected = emptySet()) }
            refreshAll()
            onDone(result.first, result.second)
            _messages.tryEmit(
                result.third ?: if (result.second > 0) "已重命名 ${result.first} 项，${result.second} 项跳过" else "已重命名 ${result.first} 项"
            )
        }
    }

    private fun apkMeta(pm: android.content.pm.PackageManager, file: File): RenameExpr.Meta? = runCatching {
        @Suppress("DEPRECATION")
        val info = pm.getPackageArchiveInfo(file.absolutePath, 0) ?: return null
        val app = info.applicationInfo ?: return null
        app.sourceDir = file.absolutePath
        app.publicSourceDir = file.absolutePath
        @Suppress("DEPRECATION")
        val label = runCatching { pm.getApplicationLabel(app).toString() }.getOrNull()
        RenameExpr.Meta(
            appName = label,
            packageName = info.packageName,
            versionName = info.versionName,
            versionCode = if (android.os.Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
        )
    }.getOrNull()

    fun create(createDir: Boolean, name: String, onDone: (File?) -> Unit = {}) {
        val parent = localDirOfPane()
        viewModelScope.launch {
            var created: File? = null
            val err = withContext(Dispatchers.IO) {
                runCatching {
                    created = if (createDir) FileRepo.createDir(parent, name) else FileRepo.createFile(parent, name)
                }.exceptionOrNull()?.message
            }
            refresh()
            // 压缩包在另一栏时，当前栏是本地目录：已有的重读逻辑就是对的目标
            onDone(created)
            created?.let { f -> WangJiScrollTarget.to(f.absolutePath) }
            _messages.tryEmit(err ?: if (createDir) "文件夹已创建" else "文件已创建")
        }
    }

    // ---------------- 压缩包 ----------------

    /**
     * 在当前栏新建文件/文件夹。
     *
     * 这一栏在压缩包里时，直接写进压缩包（空文件或目录条目），不再悄悄落到
     * 压缩包所在的本地目录 —— 用户在包里点「新建」，期望看到的东西在包里。
     */
    fun createInPane(createDir: Boolean, name: String, onDone: (String?) -> Unit = {}) {
        // 显式取出非空值：archive 来自可变的 PaneState，直接判空后智能转换不一定成立
        val archive: ArchiveLocation = activePaneState.archive ?: run {
            // 本地目录：不走压缩包，定位/打开由调用方沿用原有逻辑（回调给 null）
            create(createDir, name) { _ -> onDone(null) }
            return
        }
        if (_busy.value != null) return
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        val prefix = archive.prefix.trim('/')
        val entryName = if (prefix.isEmpty()) trimmed else "$prefix/$trimmed"
        viewModelScope.launch {
            _busy.value = OpState("正在写入压缩包…", entryName, 0, 1)
            val err = withContext(Dispatchers.IO) {
                runCatching {
                    val ok = if (createDir) {
                        // 目录用带斜杠的空条目表示，和常见压缩工具一致
                        ArchiveEdit.zipAddBytes(
                            archive.file,
                            listOf("${entryName.trimEnd('/')}/" to ByteArray(0)),
                            prefsStore.prefs.value.archiveBackup
                        )
                    } else {
                        ArchiveEdit.zipAddBytes(
                            archive.file,
                            listOf(entryName to ByteArray(0)),
                            prefsStore.prefs.value.archiveBackup
                        )
                    }
                    if (!ok) throw IOException("写入失败，压缩包可能已加密或只读")
                }.exceptionOrNull()?.message
            }
            _busy.value = null
            invalidateArchiveCache(archive.file)
            if (err == null) {
                // 刷新当前栏并把刚建出来的条目选中、滚动高亮；另一栏若开着同一个包也更新
                refreshArchiveReveal(_active.value, listOf(trimmed))
                onDone(ArchivePath.entryPath(archive.file, "$prefix/$trimmed".trim('/')))
            } else {
                onDone(null)
            }
            _messages.tryEmit(err ?: if (createDir) "已在压缩包内创建文件夹" else "已在压缩包内创建文件")
        }
    }

    /**
     * 当前栏的本地落到目录。
     *
     * 双面板里压缩包也是一栏：这一栏在包里时，真实本地目录是「压缩包所在目录」。
     * 所以「解压到当前」「在此新建」「压缩到此处」都走这里，不会往压缩包的虚拟路径写。
     */
    fun localDirOfPane(index: Int = _active.value): File {
        val p = _panes.value[index]
        return p.archive?.file?.parentFile ?: p.currentDir
    }

    // ---- 压缩包任务：进度 + 日志（解压 / 打包 / 添加共用） ----

    /** 追加一行任务日志；只保留最近 400 行，长任务不会把内存撑爆。 */
    fun appendArchiveLog(text: String, ok: Boolean = true) {
        val cur = _archiveJob.value ?: return
        val lines = if (cur.lines.size >= 400) cur.lines.takeLast(399) + text else cur.lines + text
        _archiveJob.value = cur.copy(lines = lines, ok = cur.ok && ok)
    }

    /** 开始一个新任务：弹窗从这一步拿到标题与初始日志。 */
    fun beginArchiveJob(title: String, destDir: File?, policy: ConflictPolicy = ConflictPolicy.OVERWRITE) {
        _archiveJob.value = ArchiveJobState(title = title, destDir = destDir, policy = policy)
    }

    fun finishArchiveJob(written: List<File> = emptyList()) {
        val cur = _archiveJob.value ?: return
        _archiveJob.value = cur.copy(running = false, written = written)
    }

    fun dismissArchiveJob() {
        _archiveJob.value = null
    }

    /**
     * 解压到指定目录（双面板的「解压到当前 / 解压到对面」）。
     *
     * 解压完成后：
     * - 自动刷新两栏；
     * - 目标栏若正停在这个目录，滚动并高亮刚写出的文件。
     *
     * @param names null 表示整个压缩包，非空表示只解这几个条目（目录按前缀展开）
     */
    fun extractTo(
        index: Int,
        archive: File,
        destDir: File,
        policy: ConflictPolicy,
        names: List<String>? = null,
        password: String? = null
    ) {
        if (_busy.value != null) return
        beginArchiveJob(if (names == null) "解压" else "解压选中项", destDir, policy)
        busyJob = viewModelScope.launch {
            _busy.value = OpState("正在解压…", "", 0, 0, canCancel = true)
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val progress: (String, Int, Int) -> Unit = { name, done, total ->
                        if (!isActive) throw kotlinx.coroutines.CancellationException("已取消")
                        _busy.value = OpState("正在解压…", name, done.toLong(), total.toLong(), canCancel = true)
                    }
                    val logger: (OpLogLine) -> Unit = { appendArchiveLog(it.text, it.ok) }
                    if (names == null) {
                        ArchiveJobs.extractAll(archive, destDir, policy, password, progress, logger) { !isActive }
                    } else {
                        // 选中深层目录（iapp/mm/wj）时只保留它自己这一层，
                        // 和跨栏复制同一套规则，不要凭空多出 iapp/mm 嵌套
                        val parents = names
                            .map { it.replace('\\', '/').trim('/').substringBeforeLast('/', "") }
                            .distinct()
                        val strip = parents.singleOrNull() ?: ""
                        ArchiveJobs.extractEntries(
                            archive = archive,
                            names = names,
                            destDir = destDir,
                            policy = policy,
                            password = password,
                            onProgress = progress,
                            log = logger,
                            isCancelled = { !isActive },
                            stripPrefix = strip
                        )
                    }
                }
            }
            _busy.value = null
            busyJob = null
            if (result.exceptionOrNull() is kotlinx.coroutines.CancellationException) {
                appendArchiveLog("已取消", ok = false)
                finishArchiveJob()
                refreshAll()
                return@launch
            }
            val written = result.getOrNull().orEmpty()
            finishArchiveJob(written)
            refreshAll()
            if (written.isNotEmpty()) {
                // 目标栏正好停在这个目录时才滚动高亮，否则会把用户拽到别的路径去
                val destPath = destDir.absolutePath
                val onTarget = (0..1).firstOrNull { _panes.value[it].path == destPath }
                if (onTarget != null) {
                    revealFiles(onTarget, destDir, written.map { it.name })
                }
            }
            _messages.tryEmit(
                result.fold(
                    { "已解压 ${it.size} 个文件到 ${destDir.name.ifEmpty { "/" }}" },
                    { e -> "解压失败：${e.message}" }
                )
            )
        }
    }

    /**
     * 把另一栏选中的本地文件加进当前栏正在浏览的压缩包（不切换栏，不新建页面）。
     *
     * @param index 目标栏（正在浏览压缩包的那一栏）
     */
    fun addToArchive(
        index: Int,
        zip: File,
        sources: List<String>,
        targetPath: String = "",
        level: Int = 6,
        mode: com.suibian.sunfile.data.UpdateMode = com.suibian.sunfile.data.UpdateMode.REPLACE_ALL
    ) {
        if (_busy.value != null) return
        // 弹窗地址留空 = 目标压缩包那一栏当前所在的目录；
        // 手输的路径则按包内相对路径 / 完整真实路径解析
        val openNow = _panes.value[index].archive
        val currentPrefix = if (openNow != null && openNow.file.absolutePath == zip.absolutePath) {
            openNow.prefix.trim('/')
        } else {
            ""
        }
        val prefix = if (targetPath.isBlank()) currentPrefix else resolveArchivePrefix(targetPath, zip)
        beginArchiveJob("添加到压缩包", null)
        busyJob = viewModelScope.launch {
            _busy.value = OpState("正在添加到压缩包…", "", 0, sources.size.toLong(), canCancel = true)
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val files = sources.filterNot { archiveUri(it) != null }.map { File(it) }
                    if (files.isEmpty()) throw IOException("压缩包内条目不能直接添加，请先解压出来")
                    appendArchiveLog("更新方式：${mode.label} · 压缩级别 $level")
                    ArchiveJobs.addToZip(
                        zip = zip,
                        sources = files,
                        targetPrefix = prefix,
                        backup = prefsStore.prefs.value.archiveBackup,
                        policy = mode.policy,
                        level = level,
                        onProgress = { name, done, total ->
                            if (!isActive) throw kotlinx.coroutines.CancellationException("已取消")
                            _busy.value = OpState("正在添加到压缩包…", name, done, total, canCancel = true)
                        },
                        log = { line -> appendArchiveLog(line.text, line.ok) }
                    )
                }
            }
            _busy.value = null
            busyJob = null
            finishArchiveJob()
            invalidateArchiveCache(zip)
            result.onSuccess { count ->
                if (count > 0) {
                    val names = sources.map { File(it).name }
                    val p = _panes.value[index]
                    val open = p.archive
                    if (open != null && open.file.absolutePath == zip.absolutePath) {
                        appendArchiveLog("已刷新面板", ok = true)
                        // 添加到当前这一层才高亮新条目；加到别的层级只需刷新列表
                        if (open.prefix.trim('/') == prefix) {
                            refreshArchiveReveal(index, names)
                        } else {
                            refreshPane(index)
                            refreshPane(1 - index)
                        }
                    } else {
                        refreshAll()
                    }
                }
            }
            _messages.tryEmit(
                result.fold(
                    { if (it > 0) "已添加 $it 个条目到 ${zip.name}" else "没有可添加的文件" },
                    { e -> "添加失败：${e.message}" }
                )
            )
        }
    }

    /**
     * 把「添加」弹窗里的地址解析成包内前缀。
     *
     * 地址是真实路径：可能是「包文件/包内路径」（自动填入的另一栏地址），
     * 也可能用户手输了包内相对路径（`docs`、`/docs/`）。统一归成
     * 不带首尾斜杠的相对前缀，空串即包根目录。
     */
    private fun resolveArchivePrefix(raw: String, zip: File): String {
        val normalized = raw.trim().replace('\\', '/')
        if (normalized.isEmpty()) return ""
        // 注意不能先 trim('/')：绝对路径以 / 开头，去掉就和 zip.absolutePath 对不上了，
        // 结果会把整条 /storage/... 当成包内目录，添加出来的条目全落进深路径里。
        ArchivePath.insideOf(zip, normalized)?.let { return it }
        val clean = normalized.trim('/')
        // 手输的包内路径：去掉可能带上的包名
        val slash = clean.indexOf('/')
        return if (slash >= 0 && clean.substring(0, slash).endsWith(".zip", true)) {
            clean.substring(slash + 1).trim('/')
        } else {
            clean
        }
    }

    /** 在压缩包栏里滚动并高亮刚写入的条目（按当前前缀拼出虚拟路径）。 */
    fun revealInArchive(index: Int, prefix: String, names: List<String>) {
        val p = _panes.value[index]
        val location = p.archive ?: return
        val archive = location.file
        if (location.prefix.trim('/') == prefix.trim('/')) {
            refreshArchiveReveal(index, names)
            return
        }
        val keys = names.mapNotNull { name ->
            p.entries.firstOrNull { it.name == name }?.path
                ?: ArchivePath.entryPath(archive, ArchivePath.childOf(prefix, name))
        }
        if (keys.isEmpty()) return
        mutate(index) { it.copy(selected = keys.toSet()) }
        WangJiScrollTarget.to(keys.first())
    }

    /** 取消当前的解压/打包任务 */
    fun cancelBusy() {
        busyJob?.cancel()
        busyJob = null
        _busy.value = null
        val cur = _archiveJob.value
        if (cur != null && cur.running) _archiveJob.value = cur.copy(running = false, ok = false)
    }

    /** 按选定格式创建压缩包：zip / 7z / tar / tar.gz，可设级别与密码 */
    /**
     * 后量子加密打包。
     *
     * 先把选中项打成一个**无密码**的 zip（复用成熟的压缩实现），
     * 再用 FrodoKEM + AES-256-GCM 把整包封装成 `.sunpq`，临时 zip 立刻删掉。
     * 这样压缩率不受加密层影响，解密后的内容和普通压缩包完全一致。
     */
    fun sealPq(
        paths: List<String>,
        name: String,
        password: String,
        alg: com.suibian.sunfile.data.crypto.PqSeal.Alg = com.suibian.sunfile.data.crypto.PqSeal.Alg.HYBRID,
        onDone: () -> Unit = {}
    ) {
        if (paths.isEmpty() || password.isBlank() || _busy.value != null) return
        val destDir = localDirOfPane()
        val base = name.trim().ifEmpty { "archive" }
        val fileName = if (base.endsWith(".sunpq", true)) base else "$base.sunpq"
        viewModelScope.launch {
            _busy.value = OpState("正在加密…", "", 0, 0)
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val tmp = File(getApplication<Application>().cacheDir, "pq-${System.currentTimeMillis()}.zip")
                    try {
                        com.suibian.sunfile.data.Archives.create(
                            paths.map { File(it) }, tmp,
                            com.suibian.sunfile.data.Archives.Format.ZIP, 6, null
                        ) { n, done, total ->
                            _busy.value = OpState("正在打包…", n, done.toLong(), total.toLong())
                        }
                        val dest = FileRepo.uniqueTarget(destDir, fileName)
                        _busy.value = OpState("正在加密（${alg.label}）…", "", 0, 0)
                        dest.outputStream().use { out ->
                            tmp.inputStream().use { input ->
                                com.suibian.sunfile.data.crypto.PqSeal.seal(
                                    input, out, password.toCharArray(), alg
                                )
                            }
                        }
                        paths.size
                    } finally {
                        runCatching { tmp.delete() }
                    }
                }
            }
            _busy.value = null
            mutate(_active.value) { it.copy(selected = emptySet()) }
            refreshAll()
            onDone()
            _messages.tryEmit(
                result.fold(
                    { "已加密 $it 项为 $fileName（${alg.label}）" },
                    { "加密失败：${it.message ?: "未知错误"}" }
                )
            )
        }
    }

    fun compressAs(
        paths: List<String>,
        name: String,
        format: com.suibian.sunfile.data.Archives.Format,
        level: Int = 6,
        password: String? = null,
        onDone: () -> Unit = {}
    ) {
        if (paths.isEmpty() || _busy.value != null) return
        val destDir = localDirOfPane()
        val base = name.trim().ifEmpty { "archive" }
        val fileName = if (base.endsWith(".${format.ext}", true)) base else "$base.${format.ext}"
        busyJob = viewModelScope.launch {
            beginArchiveJob("压缩为 ${format.label}", destDir)
            appendArchiveLog("→ ${paths.size} 项 → ${format.label}")
            _busy.value = OpState("正在打包…", "", 0, 0, canCancel = true)
            var before = 0L
            var after = 0L
            var created: File? = null
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val dest = FileRepo.uniqueTarget(destDir, fileName)
                    created = dest
                    before = paths.sumOf { com.suibian.sunfile.data.ArchiveEdit.treeSize(File(it)) }
                    appendArchiveLog("输出：${dest.name}")
                    val count = if (format == com.suibian.sunfile.data.Archives.Format.ZIP) {
                        com.suibian.sunfile.data.ZipArchive.create(
                            paths.map { File(it) }, dest, level, password,
                            onProgress = { p ->
                                _busy.value = OpState("正在打包…", p.currentFile, p.done.toLong(), p.total.toLong(),
                                    canCancel = true, detail = "${com.suibian.sunfile.util.Fmt.size(p.doneBytes)} / ${com.suibian.sunfile.util.Fmt.size(p.totalBytes)}")
                            },
                            isCancelled = { !isActive }
                        )
                    } else {
                        com.suibian.sunfile.data.Archives.create(
                            paths.map { File(it) }, dest, format, level, password
                        ) { n, done, total ->
                            _busy.value = OpState("正在打包…", n, done.toLong(), total.toLong(), canCancel = true)
                            if (done == 1 || done == total) appendArchiveLog("· $n（$done/$total）")
                        }
                    }
                    after = dest.length()
                    count
                }
            }
            _busy.value = null
            busyJob = null
            if (result.exceptionOrNull() is kotlinx.coroutines.CancellationException) {
                created?.delete()
                appendArchiveLog("已取消打包", ok = false)
                finishArchiveJob()
                _messages.tryEmit("已取消打包")
                return@launch
            }
            appendArchiveLog(
                result.fold(
                    { "✓ 已打包 $it 项（${com.suibian.sunfile.util.Fmt.size(after)}）" },
                    { "✗ ${it.message ?: "打包失败"}" }
                ),
                ok = result.isSuccess
            )
            finishArchiveJob()
            val made = created
            if (result.isSuccess && made != null) {
                // 打包完成后定位并高亮新压缩包
                load(_active.value, destDir.absolutePath, record = false, pushHistory = false,
                    selectAfter = setOf(made.absolutePath))
            } else {
                refreshAll()
            }
            onDone()
            _messages.tryEmit(
                result.fold(
                    {
                        // 报实际体积变化，而不是干巴巴的「已打包 3 项」
                        if (before > 0 && after > 0) {
                            val pct = ((1f - after.toFloat() / before) * 100).toInt()
                            "已打包 $it 项 · ${com.suibian.sunfile.util.Fmt.size(before)} → " +
                                "${com.suibian.sunfile.util.Fmt.size(after)}（${if (pct >= 0) "-$pct%" else "+${-pct}%"}）"
                        } else {
                            "已打包 $it 项为 ${format.label}"
                        }
                    },
                    { it.message ?: "打包失败" }
                )
            )
        }
    }

    /** zip 内删除若干条目（含目录前缀） */
    fun deleteArchiveEntries(zip: File, names: List<String>, index: Int = _active.value) {
        if (names.isEmpty() || _busy.value != null) return
        invalidateArchiveCache(zip)
        viewModelScope.launch {
            _busy.value = OpState("正在更新压缩包…", "", 0, 0)
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    com.suibian.sunfile.data.ArchiveEdit.zipDelete(
                        zip, names.toSet(), prefsStore.prefs.value.archiveBackup,
                        onProgress = { name, done, total -> report(name, done, total) }
                    )
                }.getOrDefault(false)
            }
            _busy.value = null
            if (ok) {
                // 删除后两栏都刷新：另一个面板可能正开着同一个包
                clearSelection(index)
                refreshAll()
            }
            _messages.tryEmit(if (ok) "已从压缩包删除 ${names.size} 项" else "更新压缩包失败（加密包不能修改）")
        }
    }

    fun renameArchiveEntry(zip: File, oldName: String, newName: String, index: Int = _active.value) {
        if (_busy.value != null) return
        invalidateArchiveCache(zip)
        viewModelScope.launch {
            _busy.value = OpState("正在更新压缩包…", oldName, 0, 1)
            val ok = withContext(Dispatchers.IO) {
                runCatching { com.suibian.sunfile.data.ArchiveEdit.zipRename(zip, oldName, newName, prefsStore.prefs.value.archiveBackup) }.getOrDefault(false)
            }
            _busy.value = null
            if (ok) refreshPane(index)
            _messages.tryEmit(if (ok) "已重命名压缩包条目" else "重命名失败（加密包不可写或目标重名）")
        }
    }

    fun zipDeleteEntries(zip: File, names: List<String>, onDone: () -> Unit = {}) {
        if (names.isEmpty() || _busy.value != null) return
        invalidateArchiveCache(zip)
        viewModelScope.launch {
            _busy.value = OpState("正在更新压缩包…", "", 0, 0)
            val backup = prefsStore.prefs.value.archiveBackup
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    com.suibian.sunfile.data.ArchiveEdit.zipDelete(
                        zip, names.toSet(), backup,
                        onProgress = { name, done, total -> report(name, done, total) }
                    )
                }.getOrDefault(false)
            }
            _busy.value = null
            onDone()
            _messages.tryEmit(if (ok) "已从压缩包删除 ${names.size} 项" else "更新压缩包失败")
        }
    }

    /** 压缩包内重命名；改完整路径即可实现移动 */
    fun zipRenameEntry(zip: File, oldName: String, newName: String, onDone: (Boolean) -> Unit = {}) {
        if (_busy.value != null) return
        invalidateArchiveCache(zip)
        viewModelScope.launch {
            _busy.value = OpState("正在更新压缩包…", "", 0, 1)
            val backup = prefsStore.prefs.value.archiveBackup
            val ok = withContext(Dispatchers.IO) {
                runCatching { com.suibian.sunfile.data.ArchiveEdit.zipRename(zip, oldName, newName, backup) }.getOrDefault(false)
            }
            _busy.value = null
            onDone(ok)
            _messages.tryEmit(if (ok) "已重命名" else "重命名失败，检查名称是否重复")
        }
    }

    /** 编辑器保存后把内容写回压缩包条目 */
    fun zipPutEntry(zip: File, entry: String, bytes: ByteArray, onDone: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
        invalidateArchiveCache(zip)
            _busy.value = OpState("正在写回压缩包…", entry, 0, 0)
            val backup = prefsStore.prefs.value.archiveBackup
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    com.suibian.sunfile.data.ArchiveEdit.zipPut(
                        zip, entry, bytes, backup,
                        onProgress = { name, done, total -> report(name, done, total) }
                    )
                }.getOrDefault(false)
            }
            _busy.value = null
            onDone(ok)
            _messages.tryEmit(if (ok) "已更新压缩包内的 $entry" else "写回失败")
        }
    }

    /** 设置某类型的默认打开方式，同时镜像到 SunMT2/openMethod */
    fun setOpenWith(ext: String, mode: OpenMode?) {
        prefsStore.setOpenWith(ext, mode)
        val ctx = getApplication<Application>()
        if (mode == null) com.suibian.sunfile.data.Mt2.clearOpenMethod(ctx, ext)
        else com.suibian.sunfile.data.Mt2.writeOpenMethod(ctx, ext, mode.name)
    }

    fun clearAllOpenWith() {
        val ctx = getApplication<Application>()
        prefsStore.prefs.value.openWith.keys.forEach { com.suibian.sunfile.data.Mt2.clearOpenMethod(ctx, it) }
        prefsStore.clearOpenWith()
        _messages.tryEmit("已清除全部默认打开方式")
    }

    suspend fun checksumOf(file: File, algorithm: String): String = withContext(Dispatchers.IO) {
        runCatching { FileRepo.checksum(file, algorithm) }.getOrElse { "计算失败：${it.message}" }
    }

    // ---------------- 偏好 ----------------

    fun updatePrefs(block: (AppPrefs) -> AppPrefs) {
        prefsStore.update(block)
        refreshAll()
    }

    fun toggleHidden() = updatePrefs { it.copy(showHidden = !it.showHidden) }

    fun setSort(mode: SortMode) = updatePrefs { it.copy(sort = it.sort.nextFor(mode)) }

    fun toggleAccelerator() = prefsStore.update { it.copy(useAccelerator = !it.useAccelerator) }

    fun toggleAutoCheck() = prefsStore.update { it.copy(autoCheckUpdate = !it.autoCheckUpdate) }

    fun setEditorPrefs(
        fontSize: Int? = null,
        wrap: Boolean? = null,
        lineNumbers: Boolean? = null,
        completion: Boolean? = null
    ) {
        prefsStore.update {
            it.copy(
                editorFontSize = fontSize ?: it.editorFontSize,
                editorWrap = wrap ?: it.editorWrap,
                editorLineNumbers = lineNumbers ?: it.editorLineNumbers,
                editorCompletion = completion ?: it.editorCompletion
            )
        }
    }

    /** 流畅模式：只影响超大文件的编辑输入表现，不会删除或覆盖已有文字。 */
    fun setEditorSmoothMode(enabled: Boolean) {
        if (prefsStore.prefs.value.editorSmoothMode == enabled) return
        prefsStore.update { it.copy(editorSmoothMode = enabled) }
    }

    /** 修改权限位（需要 root 才能作用于系统目录） */
    fun chmod(target: String, mode: String, onDone: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                Shell.chmod(target, mode) || runCatching {
                    val f = File(target)
                    var applied = true
                    val perms = mode.padStart(3, '0').takeLast(3)
                    val owner = perms[0].digitToInt()
                    applied = applied && f.setReadable(owner and 4 != 0, true)
                    applied = applied && f.setWritable(owner and 2 != 0, true)
                    applied = applied && f.setExecutable(owner and 1 != 0, true)
                    applied
                }.getOrDefault(false)
            }
            _messages.tryEmit(if (ok) "权限已修改为 $mode" else "修改权限失败")
            if (ok) refreshAll()
            onDone(ok)
        }
    }

    fun toggleBookmark(path: String): Boolean {
        val added = prefsStore.toggleBookmark(path)
        _messages.tryEmit(if (added) "已加入收藏" else "已取消收藏")
        return added
    }

    fun requestUpdateCheck() {
        _updateTick.value += 1
    }

    // ---------------- 搜索 ----------------

    fun openSearch() {
        _search.value = _search.value.copy(
            root = activePaneState.path,
            results = emptyList(),
            contentHits = emptyList(),
            scanned = 0,
            finished = false
        )
    }

    fun updateQuery(q: String) {
        _search.value = _search.value.copy(query = q)
    }

    fun setSearchOptions(options: FileRepo.SearchOptions) {
        _search.value = _search.value.copy(options = options)
    }

    fun setSearchMode(mode: SearchMode) {
        if (_search.value.mode == mode) return
        _search.value = _search.value.copy(
            mode = mode,
            results = emptyList(),
            contentHits = emptyList(),
            finished = false,
            scanned = 0
        )
    }

    fun startSearch() {
        val s = _search.value
        if (s.query.isBlank() || s.running) return
        searchJob?.cancel()
        _search.value = s.copy(
            running = true, results = emptyList(), contentHits = emptyList(), scanned = 0, finished = false
        )
        searchJob = viewModelScope.launch {
            val rootDir = File(s.root)
            val opts = s.options
            val list = withContext(Dispatchers.IO) {
                FileRepo.search(
                    root = rootDir,
                    query = s.query,
                    options = opts,
                    onProgress = { scanned, current ->
                        _search.value = _search.value.copy(scanned = scanned, current = current)
                    },
                    cancelled = { !isActive }
                )
            }
            prefsStore.pushSearch(s.query.trim())
            _search.value = _search.value.copy(
                running = false,
                finished = true,
                results = list.map { SearchResult(it, FileRepo.relativeTo(s.root, it.path)) }
            )
        }
    }

    fun cancelSearch() {
        searchJob?.cancel()
        _search.value = _search.value.copy(running = false, finished = true)
    }

    /**
     * 刷新目录并批量选中刚写出的条目（解压完成后高亮输出文件）。
     *
     * 目标栏本来就停在这个目录时不能压历史：`revealFiles` 过去无条件
     * pushHistory，一次解压会在返回栈里多叠一层「同一个目录」。
     */
    fun revealFiles(index: Int, dir: File, names: List<String>) {
        val p = _panes.value[index]
        val sameDir = p.archive == null && p.path == dir.absolutePath
        load(index, dir.absolutePath, record = false, pushHistory = !sameDir,
            selectAfter = names.map { File(dir, it).absolutePath }.toSet())
        WangJiScrollTarget.to(names.firstOrNull()?.let { File(dir, it).absolutePath })
    }

    /** 从搜索结果跳回文件列表并选中 */
    fun revealPath(target: FileEntry) {
        val parent = target.file.parent ?: return
        load(_active.value, parent, record = true, pushHistory = true, selectAfter = setOf(target.path))
    }

    suspend fun propertiesOf(file: File): Map<String, String> = withContext(Dispatchers.IO) {
        val isDir = file.isDirectory
        val size = if (isDir) FileRepo.dirSize(file) else file.length()
        val map = linkedMapOf<String, String>()
        map["名称"] = file.name
        map["路径"] = file.absolutePath
        map["类型"] = when {
            isDir -> "文件夹"
            else -> {
                val ext = file.extension.lowercase()
                if (ext.isEmpty()) "无扩展名文件" else "${ext.uppercase()} 文件"
            }
        }
        map["大小"] = com.suibian.sunfile.util.Fmt.size(size) +
            if (isDir) "（递归统计）" else "（${size} 字节）"
        if (isDir) {
            val (d, f) = FileRepo.countChildren(file)
            map["包含"] = "$d 个文件夹，$f 个文件"
        }
        map["修改时间"] = com.suibian.sunfile.util.Fmt.time(file.lastModified())
        map["权限"] = com.suibian.sunfile.util.Fmt.permissions(file)
        map["可读"] = if (file.canRead()) "是" else "否"
        map["可写"] = if (file.canWrite()) "是" else "否"
        if (!isDir && com.suibian.sunfile.data.FileKinds.isZipReadable(file)) {
            runCatching { FileRepo.zipEntries(file).size }.getOrNull()?.let { map["压缩包条目"] = "$it 项" }
        }
        map
    }
}
