package gov.anzong.androidnga.db.cache

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * lou 区间计算。
 *
 * 数值全部取自真机抓到的同一帖 16 页样本（__ROWS = 306，末页 lou 300..305 共 6 条），
 * 以及安科合集帖（__ROWS = 194，10 页，末页 180..193 共 14 条）。
 */
class CacheLouRangeTest {

    @Test
    fun firstPageStartsAtZero() {
        assertEquals(0, CacheLouRange.start(1, 20))
    }

    @Test
    fun firstPageCoversZeroToNineteen() {
        assertEquals(19, CacheLouRange.end(1, 20, 306, true))
        assertEquals(20, CacheLouRange.expectedCount(1, 20, 306, true))
        assertEquals(0..19, CacheLouRange.expectedLous(1, 20, 306, true))
    }

    @Test
    fun secondPageStartsAtTwenty() {
        assertEquals(20, CacheLouRange.start(2, 20))
        assertEquals(39, CacheLouRange.end(2, 20, 306, true))
    }

    @Test
    fun lastPageIsTrimmedByTotalRows() {
        // 306 个位置，每页 20 => 16 页，末页只剩 300..305 共 6 条
        assertEquals(300, CacheLouRange.start(16, 20))
        assertEquals(305, CacheLouRange.end(16, 20, 306, true))
        assertEquals(6, CacheLouRange.expectedCount(16, 20, 306, true))
        assertEquals(300..305, CacheLouRange.expectedLous(16, 20, 306, true))
    }

    @Test
    fun collectionTopicLastPageUsesItsOwnRows() {
        // 安科合集帖：__ROWS = 194，10 页，末页 180..193
        assertEquals(180, CacheLouRange.start(10, 20))
        assertEquals(193, CacheLouRange.end(10, 20, 194, true))
        assertEquals(14, CacheLouRange.expectedCount(10, 20, 194, true))
    }

    @Test
    fun untrustedRowsNeverProduceExpectedCount() {
        // 网页兜底那套估算出来的 totalRows 不可信，不能拿去标删除
        assertEquals(0, CacheLouRange.expectedCount(3, 20, 999, false))
        assertEquals(IntRange.EMPTY, CacheLouRange.expectedLous(3, 20, 999, false))
        // 区间仍然算得出来（按满容量），只当参考
        assertEquals(59, CacheLouRange.end(3, 20, 999, false))
    }

    @Test
    fun zeroCapacityFallsBackToTwenty() {
        assertEquals(0, CacheLouRange.start(1, 0))
        assertEquals(19, CacheLouRange.end(1, 0, 306, true))
    }

    @Test
    fun zeroRowsProducesEmptyRange() {
        assertEquals(0, CacheLouRange.expectedCount(1, 20, 0, true))
        assertEquals(IntRange.EMPTY, CacheLouRange.expectedLous(1, 20, 0, true))
    }

    @Test
    fun pageBeyondLastPageYieldsNothing() {
        // 第 17 页已经越过末页，不该有任何「应有 lou」
        val range = CacheLouRange.expectedLous(17, 20, 306, true)
        assertEquals(320, CacheLouRange.start(17, 20))
        // end 被 totalRows 夹到 305，start 320 > end 305，区间为空
        assertEquals(IntRange.EMPTY, range)
    }

    @Test
    fun missingLousAreExactlyTheGaps() {
        // scan 帖第 1 页实际返回的 lou 里缺 2、9
        val expected = CacheLouRange.expectedLous(1, 20, 306, true).toList()
        val actual = listOf(0, 1, 3, 4, 5, 6, 7, 8, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19)
        val missing = expected.filterNot { actual.contains(it) }
        assertEquals(listOf(2, 9), missing)
    }
}
