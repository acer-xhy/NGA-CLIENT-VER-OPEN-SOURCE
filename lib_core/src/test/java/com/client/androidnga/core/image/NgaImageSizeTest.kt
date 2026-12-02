package com.client.androidnga.core.image

import com.client.androidnga.core.data.model.ThreadPostInfo
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 文件名尺寸编码的解析口径。
 *
 * 样本全部取自真实帖子（tid=48000422），期望值已经逐张下载并读过像素：
 * 只改编码规则不改这些期望值，说明是解析退化，不是“图片换了”。
 */
class NgaImageSizeTest {

    @Test
    fun parsesPortraitAttachment() {
        // 实测 576x1024
        assertArrayEquals(
            intArrayOf(576, 1024),
            NgaImageSize.fromUrl("https://img.nga.cn/attachments/mon_202611/28/-4qiozQ68-beydK2bT1kSg0-sg.jpg")
        )
        // 实测 720x1280
        assertArrayEquals(
            intArrayOf(720, 1280),
            NgaImageSize.fromUrl("https://img.nga.cn/attachments/mon_202611/28/-4qiozQ68-bimqZcT3cSk0-zk.jpg")
        )
    }

    @Test
    fun parsesThreeCharacterSide() {
        assertArrayEquals(
            intArrayOf(1320, 1456),
            NgaImageSize.fromUrl("./mon_202611/28/-4qiozQ69-iqd2K2sT3cS10o-14g.webp")
        )
    }

    @Test
    fun parsesWhenCdnAppendsSecondExtension() {
        assertArrayEquals(
            intArrayOf(640, 1390),
            NgaImageSize.fromUrl("./mon_202611/28/-4qiozQ69-igwdZdT1kShs-12m.jpg.medium.jpg")
        )
    }

    @Test
    fun parsesNearSquare() {
        assertArrayEquals(
            intArrayOf(736, 981),
            NgaImageSize.fromUrl("./mon_202611/28/-4qiozQ68-arboZaT3cSkg-r9.jpg")
        )
        assertArrayEquals(
            intArrayOf(736, 920),
            NgaImageSize.fromUrl("./mon_202611/28/-4qiozQ68-bvqqZkT3cSkg-pk.jpg")
        )
    }

    @Test
    fun returnsNullForUserFileHost() {
        // user-file 族没有尺寸段
        assertNull(
            NgaImageSize.fromUrl("https://user-file.nga.cn/16/40/3s/67360902Q1qjsodq41iZjSn8-d3.jpg")
        )
    }

    @Test
    fun returnsNullForEmptyOrForeignUrl() {
        assertNull(NgaImageSize.fromUrl(null))
        assertNull(NgaImageSize.fromUrl(""))
        assertNull(NgaImageSize.fromUrl("https://example.com/a/b/c.jpg"))
        assertNull(NgaImageSize.fromUrl("https://img.nga.cn/attachments/mon_202611/28/-4qiozQ68-beydK2bT1kSg0-sg"))
    }

    @Test
    fun rejectsAbsurdSides() {
        // 1x1 这种明显是误匹配，占位没有意义
        assertNull(NgaImageSize.fromUrl("./mon_202611/28/xS1-1.jpg"))
        // 0 值同样拒绝：0 高会让图片在布局里直接消失
        assertNull(NgaImageSize.fromUrl("./mon_202611/28/xS0-0.jpg"))
        assertNull(NgaImageSize.fromUrl("./mon_202611/28/xS0-sg.jpg"))
        // 溢出保护：单边超过 100000 视为异常编码，不再当真实尺寸
        assertNull(NgaImageSize.fromUrl("./mon_202611/28/xT3cS255t-m8.jpg"))
    }

    @Test
    fun parsesLongScreenshot() {
        // 1080x12000：长截图是真实存在的正文图，过去被「长宽比 0.12~8」拦掉，
        // 只能等加载完再撑高，跳楼后回看就会长一截
        assertArrayEquals(
            intArrayOf(1080, 12000),
            NgaImageSize.fromUrl("./mon_202611/28/-4qiozQ68-aaaaT1kSu0-99c.jpg")
        )
    }

    @Test
    fun parsesWideBanner() {
        // 12000x800：超宽横幅同理，不能因为「太宽」就否决
        assertArrayEquals(
            intArrayOf(12000, 800),
            NgaImageSize.fromUrl("./mon_202611/28/-4qiozQ68-bbbbT3cS99c-m8.jpg")
        )
    }

    @Test
    fun collectKeepsLongScreenshotSizes() {
        val raw = "[img]./mon_202611/28/-4qiozQ68-aaaaT1kSu0-99c.jpg[/img]"
        val sizes = NgaImageSize.collect(raw)
        assertEquals(1, sizes.size)
        assertEquals(12000, sizes["./mon_202611/28/-4qiozQ68-aaaaT1kSu0-99c.jpg"]?.height)
    }

    @Test
    fun collectsSizesFromRealPostContent() {
        // 真实 0 楼原文的形态：裸 [img]，图片之间夹着文字与 [s:] 表情
        val raw = "先来一张\n" +
                "[img]./mon_202611/28/-4qiozQ68-beydK2bT1kSg0-sg.jpg[/img]\n" +
                "[s:ac:blink]\n" +
                "[img]https://user-file.nga.cn/16/40/3s/67360902Q1qjsodq41iZjSn8-d3.jpg[/img]\n" +
                "[img]./mon_202611/28/-4qiozQ68-bimqZcT3cSk0-zk.jpg[/img]"

        val sizes = NgaImageSize.collect(raw)

        // 只有两张 NGA 附件能算出尺寸；外站图算不出来，**不进表**（不能塞 0）
        assertEquals(2, sizes.size)
        assertEquals(576, sizes["./mon_202611/28/-4qiozQ68-beydK2bT1kSg0-sg.jpg"]?.width)
        assertEquals(1024, sizes["./mon_202611/28/-4qiozQ68-beydK2bT1kSg0-sg.jpg"]?.height)
        assertEquals(720, sizes["./mon_202611/28/-4qiozQ68-bimqZcT3cSk0-zk.jpg"]?.width)
        assertEquals(1280, sizes["./mon_202611/28/-4qiozQ68-bimqZcT3cSk0-zk.jpg"]?.height)
        assertFalse(sizes.containsKey("https://user-file.nga.cn/16/40/3s/67360902Q1qjsodq41iZjSn8-d3.jpg"))
    }

    @Test
    fun collectToleratesImgAttributesAndCase() {
        // 带属性的 [img width=..] 与大小写混写都要能扫到；同一张图重复出现只留一条
        val raw = "[IMG width=100 height=200]./mon_202611/28/-4qiozQ68-arboZaT3cSkg-r9.jpg[/IMG]" +
                "[img]./mon_202611/28/-4qiozQ68-arboZaT3cSkg-r9.jpg[/img]"

        val sizes = NgaImageSize.collect(raw)

        assertEquals(1, sizes.size)
        assertEquals(736, sizes["./mon_202611/28/-4qiozQ68-arboZaT3cSkg-r9.jpg"]?.width)
        assertEquals(981, sizes["./mon_202611/28/-4qiozQ68-arboZaT3cSkg-r9.jpg"]?.height)
    }

    @Test
    fun collectReturnsEmptyForContentWithoutImages() {
        assertTrue(NgaImageSize.collect(null).isEmpty())
        assertTrue(NgaImageSize.collect("").isEmpty())
        assertTrue(NgaImageSize.collect("纯文字，没有图").isEmpty())
        // 只有开标签没有闭标签，不能硬猜
        assertTrue(NgaImageSize.collect("[img]./mon_202611/28/-4qiozQ68-beydK2bT1kSg0-sg.jpg").isEmpty())
    }

    @Test
    fun collectForPostMergesHotReplySizesIntoHostFloor() {
        val host = ThreadPostInfo().apply {
            rawContent = "[img]./mon_202611/28/-4qiozQ68-beydK2bT1kSg0-sg.jpg[/img]"
            hotReplies = mutableListOf(
                ThreadPostInfo().apply {
                    rawContent = "[img]./mon_202611/28/-4qiozQ69-iqd2K2sT3cS10o-14g.webp[/img]"
                }
            )
        }

        val sizes = NgaImageSize.collectForPost(host)

        // 热评渲染在 0 楼的 sink 下，它的图必须并进宿主楼层的表
        assertEquals(2, sizes.size)
        assertEquals(576, sizes["./mon_202611/28/-4qiozQ68-beydK2bT1kSg0-sg.jpg"]?.width)
        assertEquals(1024, sizes["./mon_202611/28/-4qiozQ68-beydK2bT1kSg0-sg.jpg"]?.height)
        assertEquals(1320, sizes["./mon_202611/28/-4qiozQ69-iqd2K2sT3cS10o-14g.webp"]?.width)
        assertEquals(1456, sizes["./mon_202611/28/-4qiozQ69-iqd2K2sT3cS10o-14g.webp"]?.height)
    }

    @Test
    fun collectForPostIsEmptyWhenNothingCanBeParsed() {
        val host = ThreadPostInfo().apply {
            rawContent = "https://user-file.nga.cn/16/40/3s/x.jpg 这种外站图没有编码"
            hotReplies = mutableListOf(
                ThreadPostInfo().apply { rawContent = "[img]https://user-file.nga.cn/16/40/3s/y.jpg[/img]" }
            )
        }

        // 算不出来就一条都不写，不能为「有图但没尺寸」塞 0
        assertTrue(NgaImageSize.collectForPost(host).isEmpty())
    }
}
