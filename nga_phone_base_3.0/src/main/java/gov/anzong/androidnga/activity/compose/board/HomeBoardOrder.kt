package gov.anzong.androidnga.activity.compose.board

/**
 * 收藏板块的排序规则。
 *
 * 抽成无副作用的纯函数，是因为原来这段规则埋在 [ForumBoardModel.applyBookmarkOrder] 里，
 * 和落盘副作用搅在一起，只能靠手点验证。规则本身只有三条：
 *
 * - 按 [orderIds] 给出的顺序排列；
 * - [orderIds] 里不存在、或重复出现的 id 一律忽略（重复只取第一次）；
 * - 没出现在 [orderIds] 里的条目按原顺序补到末尾，保证并发增删时不丢条目。
 *
 * 返回值长度恒等于入参，调用方不需要再判断"条目数对不对"。
 */
internal object HomeBoardOrder {

    /**
     * @param items 当前条目，顺序即原顺序
     * @param idOf 取条目 id
     * @param orderIds 目标顺序，允许重复、允许含不存在的 id
     */
    fun <T> resolve(
        items: List<T>,
        idOf: (T) -> String,
        orderIds: List<String>,
    ): List<T> {
        if (items.isEmpty() || orderIds.isEmpty()) {
            return items
        }

        // 同一个 id 出现多次时以第一次为准；重复的条目会走「未命中」那条路补到末尾，
        // 因此不会因为 id 重复而丢数据。
        val firstIndexById = HashMap<String, Int>(items.size)
        items.forEachIndexed { index, item ->
            firstIndexById.putIfAbsent(idOf(item), index)
        }

        val picked = BooleanArray(items.size)
        val result = ArrayList<T>(items.size)
        orderIds.forEach { id ->
            val index = firstIndexById[id] ?: return@forEach
            if (!picked[index]) {
                picked[index] = true
                result.add(items[index])
            }
        }
        items.forEachIndexed { index, item ->
            if (!picked[index]) {
                result.add(item)
            }
        }
        return result
    }
}
