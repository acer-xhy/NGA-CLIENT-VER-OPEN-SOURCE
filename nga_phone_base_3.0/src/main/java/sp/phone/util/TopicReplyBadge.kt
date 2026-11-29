package sp.phone.util

/**
 * 列表里「回复数 (+新增)」的文案。
 *
 * 增量口径是「上次阅读之后新增了多少楼」，不是「还有多少楼没读」：
 * 旧实现拿最后看到的楼层号 readFloor 去减回复数，只翻了第 1 页的长帖会显示成
 * 「300 (+281)」，看着像整帖都在变更，实际一条新回复都没有。
 *
 * readRows 是上次阅读时服务端给出的总楼数（含主楼），回复数是总楼数减主楼，
 * 所以当前总楼数用 replies + 1 还原，两者相减才是新增。
 */
object TopicReplyBadge {

    @JvmStatic
    fun format(replies: Int, readRows: Int): String {
        if (readRows <= 0) {
            return replies.toString()
        }
        val unread = replies + 1 - readRows
        return if (unread > 0) {
            replies.toString() + " (+" + unread + ")"
        } else {
            replies.toString()
        }
    }
}
