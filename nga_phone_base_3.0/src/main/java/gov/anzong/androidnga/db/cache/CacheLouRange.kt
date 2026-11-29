package gov.anzong.androidnga.db.cache

/**
 * 一页覆盖的 lou 区间。
 *
 * NGA 的整帖分页是按 lou 切的，不是按「现存楼层偏移」切的：
 * 第 N 页 = [(N-1)*capacity, min(N*capacity-1, 总位置数-1)]。
 * 实测同一帖连抓 16 页，每页 lou 都严格落在自己的 20 区间内，跨页零重叠、零补位，
 * 删楼只是让区间里少几个 lou，后面的楼不会前移。
 *
 * 所以「这一页少了几楼」= 区间内的 lou 减去实际返回的 lou；
 * 删楼判定必须以 lou 为准，不能拿「本页满不满 20 条」当门槛（缺楼的页本来就只有 18/19 条）。
 */
object CacheLouRange {

    /** 服务端没给页容量时的兜底 */
    const val DEFAULT_CAPACITY = 20

    fun start(page: Int, capacity: Int): Int {
        val cap = if (capacity > 0) capacity else DEFAULT_CAPACITY
        return (page - 1) * cap
    }

    /**
     * 本页最后一个 lou。
     *
     * 末页上界由「总位置数」决定；总位置数不可信时（网页兜底那套估算值）按「满容量」记，
     * 只当参考，不能拿去标删除。
     */
    fun end(page: Int, capacity: Int, totalRows: Int, rowsTrusted: Boolean): Int {
        val cap = if (capacity > 0) capacity else DEFAULT_CAPACITY
        val fullEnd = page * cap - 1
        return if (rowsTrusted && totalRows > 0) minOf(fullEnd, totalRows - 1) else fullEnd
    }

    /** 本页理论上应该有几条 lou；总位置数不可信时返回 0，表示「不知道，别判删」 */
    fun expectedCount(page: Int, capacity: Int, totalRows: Int, rowsTrusted: Boolean): Int {
        if (!rowsTrusted || totalRows <= 0) {
            return 0
        }
        val start = start(page, capacity)
        val end = end(page, capacity, totalRows, rowsTrusted)
        return if (end >= start) end - start + 1 else 0
    }

    /** 本页区间内的完整 lou 集合，用于和实际返回的 lou 求差 */
    fun expectedLous(page: Int, capacity: Int, totalRows: Int, rowsTrusted: Boolean): IntRange {
        if (!rowsTrusted || totalRows <= 0) {
            return IntRange.EMPTY
        }
        val start = start(page, capacity)
        val end = end(page, capacity, totalRows, rowsTrusted)
        return if (end >= start) start..end else IntRange.EMPTY
    }
}
