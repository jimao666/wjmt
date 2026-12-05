package com.suibian.sunfile.data

/**
 * 路径状态。用来把「不存在」和「存在但读不到」分开 ——
 * 两者在 UI 上必须说不同的话，否则用户会以为是自己写错了路径。
 */
enum class PathState { DIR, FILE, DENIED, MISSING }

/**
 * 系统选目录（SAF）拿到的 tree URI 与真实路径之间的换算。
 *
 * 只有 `com.android.externalstorage.documents` 这个提供者的 docId 是「卷:相对路径」，
 * 能直接映射成 `/storage/...`。别的提供者（Termux、网盘、第三方文件管理器、压缩包浏览）
 * 的 docId 是它们自己的编号或相对路径，**不能**套用同一个前缀：
 * 以前一律拼成 `/storage/<docId>`，Termux 的家目录就被拼成了
 * `/storage/data/data/com.termux/files/home`，点开当然是「目录不存在」。
 *
 * 这里只做有把握的换算：externalstorage 按卷名映射，看起来就是绝对路径的直接用，
 * 其余返回 null，交给 SAF 通道浏览，绝不瞎拼一条不存在的路径。
 */
object SafPath {

    const val EXTERNAL_AUTHORITY = "com.android.externalstorage.documents"

    /**
     * tree URI 的 docId → 真实路径。拿不准时返回 null。
     *
     * @param authority URI 的 authority，例如 `com.android.externalstorage.documents`
     * @param docId `DocumentsContract.getTreeDocumentId(uri)` 的结果
     */
    fun toRealPath(authority: String?, docId: String): String? {
        val id = docId.trim()
        if (id.isEmpty()) return null

        if (authority == EXTERNAL_AUTHORITY) {
            val volume = id.substringBefore(':', "")
            val rel = id.substringAfter(':', "")
            val base = when {
                volume.isEmpty() || volume == "primary" -> "/storage/emulated/0"
                // 少数 ROM 把主存储报成 home
                volume == "home" -> "/storage/emulated/0"
                else -> "/storage/$volume"
            }
            return normalize(if (rel.isBlank()) base else "$base/$rel")
        }

        // 其余提供者：docId 本身可能就是绝对路径（Termux 的就是，只是省了前导斜杠）
        if (id.startsWith("/")) return normalize(id)
        // 形如 data/data/com.termux/files/home 的相对路径，补个斜杠就是真实路径。
        // 带冒号的一律不猜：那是「卷:相对路径」的写法，换到别的提供者上没有意义。
        if (!id.contains(':') && id.contains('/') && id.all { it.isLetterOrDigit() || it in "/._-~" }) {
            return normalize("/$id")
        }
        return null
    }

    /** 这个 docId 是否明显不是路径（网盘的文件 ID 那种），用来决定要不要尝试 SAF 浏览 */
    fun looksLikePath(docId: String): Boolean = toRealPath(null, docId) != null

    /**
     * 合并重复斜杠、去掉末尾斜杠，空串归一成 `/`。
     * 手输的 `//storage//emulated/0/` 与 `safTreeToPath` 拼出来的路径都走这里。
     */
    fun normalize(path: String): String {
        val p = path.trim()
        if (p.isEmpty()) return "/"
        val sb = StringBuilder(p.length)
        var prevSlash = false
        for (c in p) {
            if (c == '/') {
                if (!prevSlash) sb.append('/')
                prevSlash = true
            } else {
                sb.append(c)
                prevSlash = false
            }
        }
        val out = sb.toString().let { if (it.length > 1) it.trimEnd('/') else it }
        return out.ifEmpty { "/" }
    }

    /**
     * 解析 `Shell.probe` 那条脚本的输出：`D` / `F`，或者 stat 的报错原文。
     *
     * 关键是「Permission denied」不能被当成不存在 —— 那正是以前把
     * /data/data/... 报成「目录不存在」的原因。
     */
    fun parseProbe(out: String, err: String = ""): PathState {
        val text = out.trim()
        if (text == "D") return PathState.DIR
        if (text == "F") return PathState.FILE

        val all = (text + "\n" + err).lowercase()
        if (all.contains("permission denied") || all.contains("not permitted")) return PathState.DENIED
        // 先认错误原文，再认 stat 的类型名：'No such file or directory' 本身也以 directory 结尾
        if (all.contains("no such file") || all.contains("not found") || text.startsWith("stat:")) {
            return PathState.MISSING
        }
        // 输出为空说明 shell 这条路本身没跑通，别断言「不存在」
        if (all.isBlank()) return PathState.DENIED
        if (text == "directory" || text.endsWith(" directory")) return PathState.DIR
        // stat 认得它，只是不是目录（普通文件 / 符号链接 / 设备节点）：算存在
        return PathState.FILE
    }
}
