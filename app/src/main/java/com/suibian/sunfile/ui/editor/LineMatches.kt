package com.suibian.sunfile.ui.editor

/** 搜索结果按偏移递增且互不重叠。只遍历与当前逻辑行相交的范围，换行由 Sora 裁剪。 */
internal inline fun forEachLineMatch(ranges: List<IntRange>, left: Int, right: Int, emit: (Int, Int) -> Unit) {
    var low = 0
    var high = ranges.size
    while (low < high) {
        val mid = (low + high) ushr 1
        if (ranges[mid].last < left) low = mid + 1 else high = mid
    }
    while (low < ranges.size) {
        val hit = ranges[low++]
        if (hit.first >= right) break
        val start = maxOf(hit.first, left)
        val end = minOf(hit.last + 1, right)
        if (start < end) emit(start - left, end - left)
    }
}
