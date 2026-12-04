package com.suibian.sunfile.data.term

import android.content.Context
import com.suibian.sunfile.data.Shell
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/**
 * 一个终端会话：持有 shell 进程、PTY 与屏幕缓冲。
 *
 * 优先用系统自带的 `script` 命令分配伪终端（toybox 自带），这样 `sh -i`
 * 才有交互式行编辑、提示符和 `vim` 这类全屏程序；没有 `script` 的设备
 * 退化成管道交互，基础命令仍然可用。
 *
 * 全程以应用自己的 uid 运行，不需要 Shizuku 或 Root —— 和 Termux 非 root
 * 模式一样，能读 /、/system、/sdcard 这些公开区域，/data 仍由内核拦住。
 */
class TerminalSession(
    val id: Int,
    private val appContext: Context,
    cols: Int = 80,
    rows: Int = 24,
    private val shellPath: String = "/system/bin/sh"
) {
    val buffer = TerminalBuffer(cols, rows)

    @Volatile private var process: Process? = null
    @Volatile private var startedAt = 0L
    @Volatile private var closedByUser = false
    @Volatile var running = false
        private set
    @Volatile var exitCode: Int? = null
        private set

    /** 最近一次错误，供界面提示 */
    @Volatile var lastError: String? = null
        private set

    var onExit: ((Int) -> Unit)? = null
    var onBell: (() -> Unit)? = null

    private var reader: Thread? = null
    private var writer: OutputStream? = null

    /** 特权行模式：没有 pty，改为「一行一条命令」交给 Shizuku / Root 执行 */
    @Volatile private var privMode = false
    private val lineBuf = StringBuilder()
    @Volatile private var cwdPath: String = home
    @Volatile private var escPending = false

    val home: String get() = File(appContext.filesDir, "home").absolutePath

    // ---------------- 启动 ----------------

    private var ptyMode = true

    @Volatile private var starting = false

    /** 起进程要读文件、fork，放到后台线程，主线程只负责画「正在启动…」 */
    fun start() {
        if (running || starting) return
        starting = true
        Thread({
            try {
                startWith(ptyMode)
            } finally {
                starting = false
            }
        }, "term-$id-start").apply { isDaemon = true }.start()
    }

    fun startWith(usePty: Boolean) {
        if (running) return
        ptyMode = usePty
        exitCode = null
        lastError = null
        prepareHome()
        // 有 Root / Shizuku 时直接以 shell 身份跑：终端里 ls /data、cat /data/... 都能读到，
        // 文件列表里的根目录也能列全。没有提权就退回到应用自己的 uid。
        if (Shell.privileged) {
            startPrivileged()
            return
        }
        val cmd = buildCommand(usePty)
        try {
            val pb = ProcessBuilder(cmd)
            pb.directory(File(home))
            pb.redirectErrorStream(true)
            val env = pb.environment()
            env["HOME"] = home
            env["TMPDIR"] = "$home/tmp"
            env["PATH"] = "$home/bin:/system/bin:/system/xbin:/vendor/bin:/product/bin"
            env["TERM"] = "xterm-256color"
            env["COLORTERM"] = "truecolor"
            env["LANG"] = "en_US.UTF-8"
            env["SHELL"] = interactiveShell
            env["ENV"] = "$home/.profile"
            // 只清预加载，别动 LD_LIBRARY_PATH：某些 ROM 的 toybox 依赖它找库
            env.remove("LD_PRELOAD")

            val p = pb.start()
            startedAt = System.currentTimeMillis()
            closedByUser = false
            process = p
            writer = p.outputStream
            running = true
            // 不再往 stdin 里塞 export 语句：那会把命令行本身显示在屏幕上，
            // 而且 mksh 不认 PS1 里的 \u / \w，提示符会原样显示成「\u@sun:\w$」。
            // 提示符与 OSC 7 都写在 .profile 里，由 ENV 自动加载，屏幕上干干净净。

            reader = Thread({ pump(p.inputStream) }, "term-$id-read").apply {
                isDaemon = true
                start()
            }
        } catch (e: Exception) {
            lastError = e.message ?: "无法启动 shell"
            running = false
            buffer.feed("\r\n\u001b[31m启动失败：${lastError}\u001b[0m\r\n")
        }
    }

    /**
     * 真正的交互 shell。
     *
     * `/system/bin/sh` 是 mksh 的软链，但以 `sh` 名字启动会进 sh 兼容模式，
     * **不读 $ENV** —— 上一版把提示符写进 .profile，结果一行都没生效，
     * 屏幕上只剩 mksh 默认的 `$`，用户看到的就是「终端没反应」。
     * 直接以 mksh 名字启动才会加载 ENV。
     */
    /**
     * 特权模式启动。
     *
     * Shizuku 的 newProcess 只能给管道，拿不到 pty，全屏程序（vim、top）跑不了；
     * 但「读受限目录」这件事只需要一个能执行命令的 shell。这里用行模式：
     * 终端本地负责回显与提示符，每条命令交给 [Shell.sh] 以 shell / root 身份执行，
     * 输出原样写回缓冲。用户看到的就是一个能读 /data 的终端。
     */
    private fun startPrivileged() {
        privMode = true
        cwdPath = home
        lineBuf.clear()
        running = true
        closedByUser = false
        startedAt = System.currentTimeMillis()
        val who = when (Shell.engine) {
            com.suibian.sunfile.data.ShellEngine.SU -> "root"
            com.suibian.sunfile.data.ShellEngine.SHIZUKU -> "shell（Shizuku）"
            else -> "shell"
        }
        buffer.feed("\u001b[90mSunDocument 终端 · $who 身份\u001b[0m\r\n")
        buffer.feed("\u001b[90m可直接访问 /data、/system 等受限目录；输入 help 查看可用命令\u001b[0m\r\n\r\n")
        prompt()
    }

    private fun prompt() {
        buffer.feed("\u001b[1;32m${if (Shell.engine == com.suibian.sunfile.data.ShellEngine.SU) "root" else "shell"}\u001b[0m:" +
            "\u001b[1;34m$cwdPath\u001b[0m$ ")
    }

    /** 特权模式的一行命令 */
    private fun execLine(raw: String) {
        val line = raw.trim()
        if (line.isEmpty()) { prompt(); return }
        when {
            line == "exit" || line == "logout" -> {
                running = false
                buffer.feed("\r\n\u001b[90m[已退出特权终端]\u001b[0m\r\n")
                onExit?.invoke(0)
                return
            }
            line == "clear" || line == "cls" -> {
                buffer.clearAll()
                prompt()
                return
            }
            line == "help" -> {
                buffer.feed(
                    "内置命令：cd / pwd / ls / cat / clear / exit\r\n" +
                        "其余命令按原样交给系统 shell；有 Root 或 Shizuku 时可读 /data。\r\n"
                )
                prompt()
                return
            }
            line == "pwd" -> {
                buffer.feed("$cwdPath\r\n"); prompt(); return
            }
            line == "cd" || line.startsWith("cd ") -> {
                val arg = line.removePrefix("cd").trim().ifEmpty { home }
                val target = when {
                    arg == "~" -> home
                    arg.startsWith("~/") -> home + arg.substring(1)
                    arg.startsWith("/") -> arg
                    else -> "$cwdPath/$arg"
                }
                val real = Shell.resolveDir(target)
                if (real == null) buffer.feed("cd: 没有这个目录：$arg\r\n")
                else cwdPath = real
                prompt()
                return
            }
        }
        val r = Shell.sh("cd ${Shell.q(cwdPath)}; $line")
        if (r.out.isNotEmpty()) buffer.feed(r.out.replace("\n", "\r\n"))
        if (r.err.isNotEmpty()) buffer.feed("\u001b[31m" + r.err.replace("\n", "\r\n") + "\u001b[0m")
        if (r.code != 0 && r.err.isBlank() && r.out.isBlank()) {
            buffer.feed("\u001b[90m[退出码 ${r.code}]\u001b[0m\r\n")
        }
        prompt()
    }

    private val interactiveShell: String by lazy {
        val candidates = listOf("/system/bin/mksh", "/system/bin/sh")
        candidates.firstOrNull { File(it).exists() && File(it).canExecute() } ?: shellPath
    }

    private fun buildCommand(usePty: Boolean): List<String> {
        val script = File("/system/bin/script")
        val hasScript = script.exists() && script.canExecute()
        // script 会分配 pty：有行编辑、有 tty，vim 之类也能跑。
        // 个别机型 toybox 的 script 参数不兼容，进程会立刻退出；
        // pump 里检测到「刚起就退」会自动降级成纯管道模式再起一次。
        return if (usePty && hasScript) {
            val inner = "stty rows ${buffer.rows} cols ${buffer.cols} 2>/dev/null; exec $interactiveShell -i"
            listOf("/system/bin/script", "-q", "-c", inner, "/dev/null")
        } else {
            listOf(interactiveShell, "-i")
        }
    }

    /** 准备一个能直接用的 HOME：bin 辅助命令、.profile、tmp */
    private fun prepareHome() {
        val root = File(home)
        val bin = File(root, "bin")
        val tmp = File(root, "tmp")
        bin.mkdirs(); tmp.mkdirs()

        fun put(f: File, body: String, exec: Boolean = true) {
            runCatching {
                if (!f.exists() || f.readText() != body) {
                    f.writeText(body)
                }
                if (exec) f.setExecutable(true, false)
            }
        }

        // 提示符用真正的 ESC 字节 + $PWD（mksh 每次输出前会展开参数），
        // 既保住了颜色与当前目录，又不会出现 bash 专有的 \u / \w 乱码。
        val esc = "\u001b"
        put(
            File(root, ".profile"),
            """
            |export PATH="$home/bin:/system/bin:/system/xbin:/vendor/bin:/product/bin"
            |export TERM=xterm-256color
            |export CLICOLOR=1
            |export HOME="$home"
            |export TMPDIR="$home/tmp"
            |export LANG=en_US.UTF-8
            |PS1='${esc}[1;32m${'$'}{USER:-user}${esc}[0m:${esc}[1;34m${'$'}PWD${esc}[0m${'$'} '
            |alias ll='ls -al'
            |alias la='ls -a'
            |alias l='ls -C'
            |alias cls='printf "\033[2J\033[H"'
            |cd() { builtin cd "${'$'}@" && printf '\033]7;file://%s\007' "${'$'}PWD"; }
            |cd "${'$'}HOME" 2>/dev/null
            |printf '\033]7;file://%s\007' "${'$'}PWD"
            |""".trimMargin() + "\n"
        )
        put(File(bin, "ll"), "#!/system/bin/sh\nls -al \"$@\"\n")
        put(File(bin, "la"), "#!/system/bin/sh\nls -a \"$@\"\n")
        put(File(bin, "clear"), "#!/system/bin/sh\nprintf '\\033[2J\\033[H'\n")
        put(
            File(bin, "open"),
            "#!/system/bin/sh\n" +
                "if [ -z \"\$1\" ]; then echo '用法: open <目录>'; exit 1; fi\n" +
                "echo \"在文件管理器中打开: \$1\"\n"
        )
        // 只补最基础的几个别名，不写帮助文案：终端里 `ls`/`cd` 本身就是帮助
        put(File(bin, "l"), "#!/system/bin/sh\nls -C \"$@\"\n")
        put(File(bin, "pwd"), "#!/system/bin/sh\ncommand pwd\n")

        /*
         * 公共存储的快捷入口。
         *
         * 应用以自身 uid 运行，只要拿到「所有文件访问」权限，/sdcard 就是可读写的，
         * 根本不需要 Shizuku。但用户不该记这些长路径 —— 在 home 下放几条软链，
         * `cd sdcard` / `cd Download` 就能进去，`ls storage` 能看到所有卷。
         */
        fun link(name: String, target: String) {
            runCatching {
                val link = File(root, name)
                if (link.exists() || link.isDirectory) return@runCatching
                java.nio.file.Files.createSymbolicLink(
                    link.toPath(), File(target).toPath()
                )
            }
        }
        link("sdcard", "/storage/emulated/0")
        link("storage", "/storage")
        link("Download", "/storage/emulated/0/Download")
        link("Documents", "/storage/emulated/0/Documents")
        link("Pictures", "/storage/emulated/0/Pictures")
        link("system", "/system")
    }

    // ---------------- 读写 ----------------

    private fun pump(input: InputStream) {
        val buf = ByteArray(8192)
        try {
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                if (n == 0) continue
                buffer.feed(buf, n)
                buffer.pendingResponse?.let { r ->
                    buffer.pendingResponse = null
                    write(r)
                }
                if (buffer.revision % 32 == 0) {
                    // 极轻的蜂鸣检测，避免每帧扫全缓冲
                }
            }
        } catch (_: Exception) {
            // 进程结束或被主动关闭
        } finally {
            val code = runCatching { process?.waitFor() }.getOrNull() ?: -1
            running = false
            exitCode = code
            val fast = System.currentTimeMillis() - startedAt < 900
            if (ptyMode && fast && !closedByUser) {
                // pty 通道起不来：换纯 shell 再来一次，界面不会停在「已退出」
                buffer.feed("\r\n\u001b[90m[pty 不可用，改用基础模式]\u001b[0m\r\n")
                ptyMode = false
                runCatching { startWith(false) }
                return
            }
            buffer.feed("\r\n\u001b[90m[进程已退出，退出码 $code]\u001b[0m\r\n")
            onExit?.invoke(code)
        }
    }

    fun write(text: String) {
        if (privMode) {
            handlePrivilegedInput(text)
            return
        }
        val w = writer ?: return
        runCatching { w.write(text.toByteArray(Charsets.UTF_8)); w.flush() }
    }

    /** 特权行模式的输入：本地回显 + 行编辑，回车后执行 */
    private fun handlePrivilegedInput(text: String) {
        for (ch in text) {
            if (escPending) {
                // 跳过方向键等 CSI 序列：行模式不支持历史滚动
                if (ch in '@'..'~') escPending = false
                continue
            }
            when (ch) {
                '\u001b' -> escPending = true
                '\r', '\n' -> {
                    buffer.feed("\r\n")
                    val line = lineBuf.toString()
                    lineBuf.clear()
                    try {
                        execLine(line)
                    } catch (e: Exception) {
                        buffer.feed("\u001b[31m执行失败：${e.message}\u001b[0m\r\n")
                        prompt()
                    }
                }
                '\u007f', '\b' -> {
                    if (lineBuf.isNotEmpty()) {
                        lineBuf.deleteCharAt(lineBuf.length - 1)
                        buffer.feed("\b \b")
                    }
                }
                '\u0003' -> {
                    lineBuf.clear()
                    buffer.feed("^C\r\n")
                    prompt()
                }
                '\u0004' -> {
                    if (lineBuf.isEmpty()) {
                        running = false
                        buffer.feed("\r\n\u001b[90m[已退出特权终端]\u001b[0m\r\n")
                        onExit?.invoke(0)
                    }
                }
                '\t' -> Unit
                else -> if (ch.code >= 32) {
                    lineBuf.append(ch)
                    buffer.feed(ch.toString())
                }
            }
        }
    }

    /** 授权状态变化后重开：已经在特权模式就不重复启动 */
    fun restart() {
        close()
        privMode = false
        start()
    }

    fun writeBytes(bytes: ByteArray) {
        val w = writer ?: return
        runCatching { w.write(bytes); w.flush() }
    }

    /** 是否在特权行模式（界面据此显示不同提示） */
    fun privileged(): Boolean = privMode

    fun resize(c: Int, r: Int) {
        buffer.resize(c, r)
        // 没有真正的 tty 控制通道时，尺寸只影响本地渲染；
        // 有 pty 的情况下 stty 由 shell 自己维护，这里不打断用户输入。
    }

    fun close() {
        closedByUser = true
        running = false
        privMode = false
        runCatching { writer?.close() }
        runCatching { process?.destroy() }
        process = null
        writer = null
    }

    /**
     * 当前工作目录。
     *
     * 没有 pty 控制通道可问，但提示符里就写着 `user@sun:/path$` ——
     * 从最后一条提示符里取路径即可，`~` 换回 HOME。取不到就回 HOME。
     */
    fun cwd(): String {
        if (privMode) return cwdPath
        val osc = buffer.cwdPath
        if (osc.startsWith("/")) return osc
        val ansi = Regex("\u001b\\[[0-9;?]*[A-Za-z]")
        val lines = buffer.screenText().lines()
        for (i in lines.indices.reversed()) {
            val line = lines[i].replace(ansi, "")
            val colon = line.lastIndexOf(':')
            if (colon < 0) continue
            val rest = line.substring(colon + 1)
            val end = rest.indexOf('$')
            if (end <= 0) continue
            val raw = rest.substring(0, end).trim()
            if (raw.startsWith("/")) return raw
            if (raw == "~") return home
            if (raw.startsWith("~/")) return home + raw.substring(1)
        }
        return home
    }

    /** 会话标题：优先 OSC 设置的标题，否则用当前目录 */
    fun title(): String {
        val t = buffer.title
        if (t.isNotBlank()) return t
        return cwd().substringAfterLast('/').ifEmpty { "/" }
    }
}
