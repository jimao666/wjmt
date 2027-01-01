package com.suibian.sunfile.ui

import com.suibian.sunfile.data.TextPatch

/** Small state holder for the AI patch-review dialog; selections are patch indices. */
internal class PatchReviewState private constructor(
    val patch: TextPatch?,
    val errorMessage: String?,
    private val selected: MutableSet<Int>
) {
    val changes get() = patch?.changes.orEmpty()
    val selectedIndices: Set<Int> get() = selected.toSet()
    val canApply: Boolean get() = patch != null && selected.isNotEmpty()
    val emptyMessage: String? get() = when {
        errorMessage != null -> errorMessage
        patch == null -> null
        changes.isEmpty() -> "内容一致"
        else -> null
    }

    fun toggle(index: Int) {
        require(index in changes.indices) { "变更索引无效" }
        if (!selected.add(index)) selected.remove(index)
    }

    fun toggleAll() {
        if (selected.size == changes.size && changes.isNotEmpty()) selected.clear()
        else changes.indices.forEach(selected::add)
    }

    /** Returns null until at least one change is selected. */
    fun appliedText(): String? = if (canApply) patch!!.merge(selected) else null

    companion object {
        fun create(before: String, after: String): PatchReviewState = try {
            PatchReviewState(TextPatch.between(before, after), null, linkedSetOf())
        } catch (e: Exception) {
            PatchReviewState(null, e.message ?: "无法生成变更预览", linkedSetOf())
        }
    }
}
