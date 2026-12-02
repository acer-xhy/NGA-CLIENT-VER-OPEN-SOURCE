package sp.phone.ui.fragment

import com.client.androidnga.core.data.model.ThreadPostInfo
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 按真实楼层号定位的口径。
 *
 * 服务端每页固定 20 个楼层格、**删楼不补位**：某楼被删后那一格空着，后面的楼不往前顶。
 * 所以「lou」和「页内下标」不是一回事，测试帖第 1 页缺 8 楼就是现成反例——
 * 如果还拿 `lou % 20` 当下标，点 9 楼会落到 8 楼（实际是第 10 楼）的位置上。
 */
class ArticleListFragmentFloorIndexTest {

    private fun row(lou: Int) = ThreadPostInfo().apply {
        pid = 1000 + lou
        tid = 48000422
        this.lou = lou
    }

    @Test
    fun findsIndexInNormalPage() {
        val rows = (0 until 20).map { row(it) }
        assertEquals(0, ArticleListFragment.indexOfFloor(rows, 0))
        assertEquals(7, ArticleListFragment.indexOfFloor(rows, 7))
        assertEquals(19, ArticleListFragment.indexOfFloor(rows, 19))
    }

    @Test
    fun missingFloorShiftsSubsequentIndexes() {
        // 第 1 页缺 8 楼：下标 8 上是 9 楼，下标 9 上是 10 楼
        val lous = (0 until 20).filter { it != 8 }
        val rows = lous.map { row(it) }

        assertEquals("9 楼在缺 8 楼时排在下标 8", 8, ArticleListFragment.indexOfFloor(rows, 9))
        assertEquals("10 楼排在下标 9", 9, ArticleListFragment.indexOfFloor(rows, 10))
        assertEquals(-1, ArticleListFragment.indexOfFloor(rows, 8))
    }

    @Test
    fun targetMissingReturnsMinusOneInsteadOfLastItem() {
        val rows = listOf(row(0), row(1), row(2))
        assertEquals(-1, ArticleListFragment.indexOfFloor(rows, 99))
        // 不把「找不到」钳到末条：定位错了比不移动更伤
        assertEquals(-1, ArticleListFragment.indexOfFloor(rows, -1))
    }

    @Test
    fun emptyOrNullListIsSafe() {
        assertEquals(-1, ArticleListFragment.indexOfFloor(null, 0))
        assertEquals(-1, ArticleListFragment.indexOfFloor(emptyList(), 0))
    }
}
