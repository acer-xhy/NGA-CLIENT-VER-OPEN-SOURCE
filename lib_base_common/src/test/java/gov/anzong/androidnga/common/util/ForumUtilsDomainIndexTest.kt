package gov.anzong.androidnga.common.util

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 域名表从 5 项缩到 3 项后，已保存的下标必须按映射换算，否则用户会连到别的域名。
 *
 * 旧表：0 bbs.ngacn.cc（停服） / 1 bbs.nga.cn / 2 nga.178.com / 3 nga.donews.com（NXDOMAIN） / 4 ngabbs.com
 * 新表：0 bbs.nga.cn / 1 nga.178.com / 2 ngabbs.com
 */
class ForumUtilsDomainIndexTest {

    @Test
    fun `legacy index of dead cc domain falls back to default`() {
        assertEquals(0, ForumUtils.mapLegacyIndex(0))
    }

    @Test
    fun `legacy index of bbs ngacn cn becomes default`() {
        assertEquals(0, ForumUtils.mapLegacyIndex(1))
    }

    @Test
    fun `legacy index of nga 178 keeps pointing to nga 178`() {
        assertEquals(1, ForumUtils.mapLegacyIndex(2))
    }

    @Test
    fun `legacy index of dead donews domain falls back to default`() {
        assertEquals(0, ForumUtils.mapLegacyIndex(3))
    }

    @Test
    fun `legacy index of ngabbs becomes last slot`() {
        assertEquals(2, ForumUtils.mapLegacyIndex(4))
    }

    @Test
    fun `out of range legacy index falls back to default instead of throwing`() {
        assertEquals(0, ForumUtils.mapLegacyIndex(5))
        assertEquals(0, ForumUtils.mapLegacyIndex(99))
        assertEquals(0, ForumUtils.mapLegacyIndex(-1))
    }

    /**
     * 映射结果必须始终落在新表范围内，否则 getStringArray()[index] 会越界。
     */
    @Test
    fun `every mapped index stays inside new domain table`() {
        for (legacy in -2..10) {
            val mapped = ForumUtils.mapLegacyIndex(legacy)
            assertEquals("legacy=$legacy mapped out of range", true, mapped in 0..2)
        }
    }
}
