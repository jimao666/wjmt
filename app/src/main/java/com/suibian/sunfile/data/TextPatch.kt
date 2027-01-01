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
        fun between(before: String, after: String): TextPatch {
            require(maxOf(before.length, after.length) <= 2_000_000) { "单侧超过 200 万字符，无法预览" }
            val original = Diff.textTokens(before, 60_000)
            val revised = Diff.textTokens(after, 60_000)
            val offsets = IntArray(original.size + 1)
            original.forEachIndexed { index, token -> offsets[index + 1] = offsets[index] + token.length }
            val changes = Diff.hunks(original, revised)!!.map { hunk ->
                Change(offsets[hunk.start], hunk.start + 1, before.substring(offsets[hunk.start], offsets[hunk.end]),
                    hunk.replacement.joinToString(""))
            }
            return TextPatch(before, changes)
        }
    }
}
