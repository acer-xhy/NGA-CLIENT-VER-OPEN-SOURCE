package sp.phone.util

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 「回复数 (+新增)」的口径回归。
 *
 * 之前用 readFloor（最后一屏的楼层号）去算，长帖只翻过第 1 页就会显示几百条未读，
 * 看起来像整帖在变更；正确口径是「上次阅读时的总楼数」，只翻过一页不算新增。
 */
class TopicReplyBadgeTest {

    @Test
    fun neverReadShowsRepliesOnly() {
        assertEquals("300", TopicReplyBadge.format(300, 0))
    }

    @Test
    fun firstPageOnlyLongThreadShowsNoDelta() {
        // 上次阅读时服务端给的总楼数 = 回复数 + 主楼，本次回复数没变
        assertEquals("300", TopicReplyBadge.format(300, 301))
    }

    @Test
    fun newRepliesAfterLastReadShowDelta() {
        // 上次总楼数 301（300 回复 + 主楼），现在 305 回复 = 306 楼，新增 5 楼
        assertEquals("305 (+5)", TopicReplyBadge.format(305, 301))
    }

    @Test
    fun shrunkThreadShowsNoDelta() {
        assertEquals("300", TopicReplyBadge.format(300, 320))
    }

    @Test
    fun zeroRepliesShowsNoDelta() {
        assertEquals("0", TopicReplyBadge.format(0, 1))
    }
}
