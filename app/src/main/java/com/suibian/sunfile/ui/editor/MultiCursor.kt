package com.suibian.sunfile.ui.editor

/** 当前文档内的多个折叠光标；位置始终按文档偏移递增且去重。 */
internal data class MultiCursorSet(val offsets: List<Int> = emptyList()) {
    fun normalized(length: Int): MultiCursorSet = MultiCursorSet(offsets.asSequence().map { it.coerceIn(0, length) }.distinct().sorted().toList())
    fun clear() = MultiCursorSet()
    fun replace(document: VirtualDocument, selectionLength: Int, text: String): Int = applyMultiEdits(
        document, normalized(document.length).offsets.map { start ->
            val end = (start.toLong() + selectionLength.coerceAtLeast(0)).coerceAtMost(document.length.toLong()).toInt()
            MultiEdit(start, end, text)
        }
    )
}

internal data class MultiEdit(val start: Int, val end: Int, val text: String)

internal fun applyMultiEdits(document: VirtualDocument, edits: List<MultiEdit>): Int {
    if (edits.isEmpty()) return 0
    val source = document.snapshotText()
    val sorted = edits.asSequence().filter { it.start >= 0 && it.end >= it.start && it.end <= source.length }
        .sortedBy { it.start }.toList()
    val accepted = ArrayList<MultiEdit>()
    var boundary = -1
    for (edit in sorted) {
        if (accepted.isNotEmpty() && edit.start < boundary) continue
        accepted += edit
        boundary = edit.end
    }
    if (accepted.isEmpty()) return 0
    val out = StringBuilder(source.length)
    var cursor = 0
    var firstCaret = 0
    accepted.forEachIndexed { index, edit ->
        out.append(source, cursor, edit.start).append(edit.text)
        if (index == 0) firstCaret = out.length
        cursor = edit.end
    }
    out.append(source, cursor, source.length)
    if (out.toString() == source) return 0
    document.replaceRange(0, source.length, out.toString(), VirtualSelection(firstCaret, firstCaret))
    return accepted.size
}
