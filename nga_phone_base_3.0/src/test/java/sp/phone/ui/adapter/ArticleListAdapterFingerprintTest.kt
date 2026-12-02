package sp.phone.ui.adapter

import com.client.androidnga.core.data.model.ImageDimension
import com.client.androidnga.core.data.model.ThreadPostInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 内容指纹与 DiffUtil 判定口径。
 *
 * 两条硬约束：
 * 1. **热点回复必须参与**。热评是 0 楼的一部分，服务端只换热评、正文不动时，
 *    指纹不变会一直复用旧 AST，DiffUtil 判「内容相同」更是连重绑都不会发生。
 * 2. **图片尺寸表不能参与**。尺寸回写是布局补全，放进指纹会让每次回写都触发整楼
 *    重解析或重绑，等于把要修的高度抖动换个入口又引回来。
 */
class ArticleListAdapterFingerprintTest {

    private fun post(pid: Int, lou: Int, raw: String) = ThreadPostInfo().apply {
        this.pid = pid
        this.tid = 48000422
        this.lou = lou
        rawContent = raw
        formatHtml = "<div>$raw</div>"
        author = "楼主"
        postDate = "2026-11-28 17:11"
    }

    private fun hot(pid: Int, lou: Int, raw: String) = ThreadPostInfo().apply {
        this.pid = pid
        this.lou = lou
        rawContent = raw
        author = "热评作者"
        avatarUrl = "https://img.nga.cn/avatar/$pid.png"
        postDate = "2026-11-28 17:15"
    }

    @Test
    fun hotReplyTextChangeBreaksBothFingerprintAndSameContent() {
        val base = post(0, 0, "正文")
        base.hotReplies = mutableListOf(hot(900, 4, "第一条热评"))

        val changed = post(0, 0, "正文")
        changed.hotReplies = mutableListOf(hot(900, 4, "第一条热评，改过"))

        assertFalse(ArticleListAdapter.sameContent(base, changed, false, false))
        // ignoreScore / ignoreCacheState 只是给 payload 用的两种放宽，热评变化不该被它们放过
        assertFalse(ArticleListAdapter.sameContent(base, changed, true, false))
        assertFalse(ArticleListAdapter.sameContent(base, changed, false, true))
        assertFalse(ArticleListAdapter.sameContent(base, changed, true, true))
        assertTrue(
            "热评正文变了，指纹必须跟着变，否则缓存的 AST 永远不会重算",
            ArticleListAdapter.contentFingerprint(base) != ArticleListAdapter.contentFingerprint(changed)
        )
    }

    @Test
    fun hotReplyReorderedRebinds() {
        val left = post(0, 0, "正文")
        left.hotReplies = mutableListOf(hot(901, 1, "A"), hot(902, 2, "B"))

        val right = post(0, 0, "正文")
        right.hotReplies = mutableListOf(hot(902, 2, "B"), hot(901, 1, "A"))

        assertFalse(ArticleListAdapter.sameContent(left, right, false, false))
        assertTrue(
            ArticleListAdapter.contentFingerprint(left) != ArticleListAdapter.contentFingerprint(right)
        )
    }

    @Test
    fun hotReplyCountChangeBreaksFingerprint() {
        val one = post(0, 0, "正文")
        one.hotReplies = mutableListOf(hot(901, 1, "A"))

        val two = post(0, 0, "正文")
        two.hotReplies = mutableListOf(hot(901, 1, "A"), hot(902, 2, "B"))

        assertFalse(ArticleListAdapter.sameContent(one, two, false, false))
        assertTrue(
            ArticleListAdapter.contentFingerprint(one) != ArticleListAdapter.contentFingerprint(two)
        )
    }

    @Test
    fun imageSizeWriteBackDoesNotChangeFingerprintOrTriggerRebind() {
        val before = post(0, 0, "正文")
        before.hotReplies = mutableListOf(hot(900, 4, "热评"))
        before.imageSizes = mutableMapOf()

        val after = post(0, 0, "正文")
        after.hotReplies = mutableListOf(hot(900, 4, "热评"))
        after.imageSizes = mutableMapOf(
            "./mon_202611/28/-4qiozQ68-beydK2bT1kSg0-sg.jpg" to ImageDimension(576, 1024)
        )

        assertTrue(
            "尺寸回写只是布局补全，不能让 DiffUtil 认为内容变了",
            ArticleListAdapter.sameContent(before, after, false, false)
        )
        assertEquals(
            "尺寸回写也不能让 AST 缓存失效",
            ArticleListAdapter.contentFingerprint(before),
            ArticleListAdapter.contentFingerprint(after)
        )
    }

    @Test
    fun identicalContentStaysEqual() {
        val a = post(0, 0, "正文")
        a.hotReplies = mutableListOf(hot(900, 4, "热评"))
        val b = post(0, 0, "正文")
        b.hotReplies = mutableListOf(hot(900, 4, "热评"))

        assertTrue(ArticleListAdapter.sameContent(a, b, false, false))
        assertEquals(
            ArticleListAdapter.contentFingerprint(a),
            ArticleListAdapter.contentFingerprint(b)
        )
    }
}
