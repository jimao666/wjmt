package com.suibian.sunfile.data

/** Offsets refer to the immutable original, never to an intermediate merge. */
internal class TextPatch private constructor(val original: String, val changes: List<Change>) {
    data class Change(val start: Int, val line: Int, val removed: String, val inserted: String)

    fun merge(selected: Set<Int>): String = buildString {
        var cursor = 0
        changes.forEachIndexed { index, change ->
            if (index in selected) {
                append(original, cursor, change.start)
                append(change.inserted)
                cursor = change.start + change.removed.length
            }
        }
        append(original, cursor, original.length)
    }

    companion object {
        // Keep the terminator on its line, including CRLF and a missing final newline.
        private fun tokens(text: String): List<String> = buildList {
            var pos = 0
            while (pos < text.length) {
                require(size < 60000) { "预览最多支持 6 万行" }
                val newline = text.indexOf('\n', pos)
                val end = if (newline == -1) text.length else newline + 1
                add(text.substring(pos, end))
                pos = end
            }
        }

        fun between(before: String, after: String): TextPatch {
            require(maxOf(before.length, after.length) <= 2_000_000) { "单侧超过 200 万字符，无法预览" }
            val rows = Diff.lines(tokens(before), tokens(after))
            val changes = mutableListOf<Change>()
            var offset = 0
            var line = 1
            var i = 0
            while (i < rows.size) {
                if (rows[i].op == Diff.Op.SAME) {
                    offset += rows[i++].text.length
                    line++
                    continue
                }
                val start = offset
                val first = line
                val added = StringBuilder()
                while (i < rows.size && rows[i].op != Diff.Op.SAME) {
                    val row = rows[i++]
                    if (row.op == Diff.Op.ADD) added.append(row.text) else {
                        offset += row.text.length
                        line++
                    }
                }
                changes += Change(start, first, before.substring(start, offset), added.toString())
            }
            return TextPatch(before, changes)
        }
    }
}
