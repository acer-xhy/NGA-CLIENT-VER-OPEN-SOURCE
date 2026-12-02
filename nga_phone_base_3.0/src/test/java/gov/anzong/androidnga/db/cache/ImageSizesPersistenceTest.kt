package gov.anzong.androidnga.db.cache

import com.client.androidnga.core.data.model.ImageDimension
import com.client.androidnga.core.data.model.ThreadPostInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 图片尺寸的持久化口径。
 *
 * 三条硬约束，改实现时先回来看：
 * 1. 「没量到」只能是「不在表里」，永远不能写成 0——0 高会让图片在布局里彻底消失，
 *    比原来「加载完再撑开」更糟；
 * 2. 合并时两张表取并集，同一张图以新值为准：解析阶段只算得出文件名带编码的，
 *    外站图要等加载完成才补上，整列替换会把上次补出来的丢掉；
 * 3. 已经量过的尺寸不被覆盖：Glide 可能按采样率返回缩小过的 intrinsic，
 *    拿它盖掉解析值会让已经排好的高度变一次，等于把要修的现象又引回来。
 */
class ImageSizesPersistenceTest {

    private fun post(pid: Int, sizes: Map<String, ImageDimension>) = ThreadPostInfo().apply {
        this.pid = pid
        tid = 48000422
        rawContent = "raw"
        imageSizes = sizes.toMutableMap()
    }

    @Test
    fun encodeAndDecodeRoundTrip() {
        val sizes = mapOf(
            "./mon_202611/28/-4qiozQ68-beydK2bT1kSg0-sg.jpg" to ImageDimension(576, 1024),
            "https://user-file.nga.cn/16/40/3s/x.jpg" to ImageDimension(1080, 2400)
        )

        val json = CacheEntityMapper.encodeImageSizes(sizes)
        val restored = CacheEntityMapper.decodeImageSizes(json)

        assertEquals(sizes, restored)
    }

    @Test
    fun emptyTableEncodesToNull() {
        assertNull(CacheEntityMapper.encodeImageSizes(emptyMap()))
        assertTrue(CacheEntityMapper.decodeImageSizes(null).isEmpty())
        assertTrue(CacheEntityMapper.decodeImageSizes("").isEmpty())
        assertTrue(CacheEntityMapper.decodeImageSizes("not json").isEmpty())
    }

    @Test
    fun invalidEntryIsDroppedInsteadOfStoredAsZero() {
        // 手工写一条 0 高的记录（老版本误写、或手工改库），读回来必须当它不存在
        val restored = CacheEntityMapper.decodeImageSizes("""{"a.jpg":"0,0","b.jpg":"576,1024"}""")

        assertEquals(1, restored.size)
        assertNull(restored["a.jpg"])
        assertEquals(ImageDimension(576, 1024), restored["b.jpg"])
    }

    @Test
    fun mapToEntityAndBackKeepsSizes() {
        val source = post(
            pid = 889288359,
            sizes = mapOf("./mon_202611/28/xT1kSg0-sg.jpg" to ImageDimension(576, 1024))
        )

        val entity = CacheEntityMapper.toPostEntities(
            tid = 48000422,
            page = 1,
            posts = listOf(source),
            uid = "u1"
        ).single()
        val restored = CacheEntityMapper.toPostInfo(entity)

        assertEquals(ImageDimension(576, 1024), restored.imageSizes["./mon_202611/28/xT1kSg0-sg.jpg"])
    }

    @Test
    fun mergeTakesUnionOfBothSides() {
        // 上一轮：解析算出的两张 + 上次加载补的一张外站图
        val old = post(
            pid = 889288359,
            sizes = mapOf(
                "./mon_202611/28/aT1kSg0-sg.jpg" to ImageDimension(576, 1024),
                "https://user-file.nga.cn/x.jpg" to ImageDimension(1080, 2400)
            )
        )
        // 这一轮只重新解析出文件名带编码的那张，外站图还没加载
        val fresh = post(
            pid = 889288359,
            sizes = mapOf("./mon_202611/28/aT1kSg0-sg.jpg" to ImageDimension(576, 1024))
        )

        val oldEntity = CacheEntityMapper.toPostEntities(48000422, 1, listOf(old), "u1").single()
        val newEntity = CacheEntityMapper.toPostEntities(48000422, 1, listOf(fresh), "u1").single()

        val merged = CacheEntityMerger.mergePost(oldEntity, newEntity)
        val restored = CacheEntityMapper.decodeImageSizes(merged.imageSizesJson)

        // 关键：外站图那条不能被「新结果没有」抹掉
        assertEquals(2, restored.size)
        assertEquals(ImageDimension(1080, 2400), restored["https://user-file.nga.cn/x.jpg"])
    }

    @Test
    fun mergePrefersNewValueForSameImage() {
        val old = post(pid = 1, sizes = mapOf("a.jpg" to ImageDimension(100, 200)))
        val fresh = post(pid = 1, sizes = mapOf("a.jpg" to ImageDimension(120, 240)))

        val merged = CacheEntityMerger.mergePost(
            CacheEntityMapper.toPostEntities(48000422, 1, listOf(old), "u1").single(),
            CacheEntityMapper.toPostEntities(48000422, 1, listOf(fresh), "u1").single()
        )

        assertEquals(
            ImageDimension(120, 240),
            CacheEntityMapper.decodeImageSizes(merged.imageSizesJson)["a.jpg"]
        )
    }

    @Test
    fun mergeKeepsOldWhenNewHasNothing() {
        val old = post(pid = 1, sizes = mapOf("a.jpg" to ImageDimension(100, 200)))
        val fresh = post(pid = 1, sizes = emptyMap())

        val merged = CacheEntityMerger.mergePost(
            CacheEntityMapper.toPostEntities(48000422, 1, listOf(old), "u1").single(),
            CacheEntityMapper.toPostEntities(48000422, 1, listOf(fresh), "u1").single()
        )

        assertEquals(
            ImageDimension(100, 200),
            CacheEntityMapper.decodeImageSizes(merged.imageSizesJson)["a.jpg"]
        )
    }
}
