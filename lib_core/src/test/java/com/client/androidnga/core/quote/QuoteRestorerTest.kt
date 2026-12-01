package com.client.androidnga.core.quote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class QuoteRestorerTest {

    @Before
    fun setUp() {
        QuoteRestorer.clearForTest()
    }

    /** 10 楼，被 12 楼引用 */
    private fun rememberShopFloor() {
        QuoteRestorer.remember(
            889445688, 10,
            "<br/><br/>这栋楼的住户拟人程度这么高吗？都救命了还要卡着电梯"
        )
    }

    /** 19 楼形态：`[b]` 只包住引用头，正文在 `[/b]` 之后 */
    @Test
    fun replyToWithClosedBoldBecomesQuote() {
        rememberShopFloor()
        val content = "[b]Reply to [pid=889445688,48010897,1]Reply[/pid] Post by [uid=65508867]有夜[/uid] " +
                "(2026-11-30 15:48)[/b]<br/>你要不然先死个马？"
        val restored = QuoteRestorer.restore(content)!!

        assertTrue(restored, restored.startsWith("[quote][pid=889445688,48010897,1]Reply[/pid]"))
        assertTrue(restored, restored.contains("[b]Post by [uid=65508867]有夜[/uid] (10 楼, 2026-11-30 15:48):[/b]"))
        // 被引用楼正文要落在引用块里
        assertTrue(restored, restored.contains("这栋楼的住户拟人程度这么高吗？"))
        assertTrue(restored, restored.contains("[/quote]"))
        // 本楼自己的正文仍在引用块外面
        assertTrue(restored, restored.endsWith("你要不然先死个马？"))
        // 原文 `[/b]` 后面本来就有一个 <br/>，不能和补的换行叠成空行
        assertTrue(restored, restored.contains("[/quote]<br/><br/>你要不然先死个马？"))
        assertFalse(restored, restored.contains("[/quote]<br/><br/><br/>"))
        assertFalse(restored, restored.contains("Reply to [pid="))
    }

    /** 12 楼真实形态：`[b]` 一路包到正文末尾，没有在引用头后闭合 */
    @Test
    fun replyToSwallowingBodyKeepsBodyOutsideQuote() {
        rememberShopFloor()
        val content = "[b]Reply to [pid=889445688,48010897,1]Reply[/pid] Post by [uid=65508867]有夜[/uid] " +
                "(2026-11-30 15:48)实际上，住了20层以上就发现，各种卡电梯的奇葩太多了。[/b]"
        val restored = QuoteRestorer.restore(content)!!

        assertTrue(restored, restored.contains("(10 楼, 2026-11-30 15:48):[/b]"))
        assertTrue(restored, restored.contains("这栋楼的住户拟人程度这么高吗？"))
        assertTrue(restored, restored.endsWith("实际上，住了20层以上就发现，各种卡电梯的奇葩太多了。"))
        // 本楼正文不该还被 [b] 包着
        assertFalse(restored, restored.endsWith("[/b]"))
    }

    /** 被引用楼不在手里时原样返回，等之后拿到再补 */
    @Test
    fun unknownRefIsLeftUntouched() {
        val content = "[b]Reply to [pid=889445889,48010897,1]Reply[/pid] Post by [uid=65995964]dpdpdpdpd[/uid] " +
                "(2026-11-30 15:50)[/b]<br/>你要不然先死个马？"
        assertEquals(content, QuoteRestorer.restore(content))
    }

    /** 先看到引用、后拿到被引用楼：同一条引用再补一次就该补上 */
    @Test
    fun laterRememberFillsPreviouslyUnresolvedQuote() {
        val content = "[b]Reply to [pid=889445889,48010897,1]Reply[/pid] Post by [uid=65995964]dpdpdpdpd[/uid] " +
                "(2026-11-30 15:50)[/b]<br/>你要不然先死个马？"
        assertEquals(content, QuoteRestorer.restore(content))

        QuoteRestorer.remember(889445889, 19, "<br/>好家伙，浙里张口就aoe地域黑。")
        val restored = QuoteRestorer.restore(content)!!
        assertTrue(restored, restored.contains("(19 楼, 2026-11-30 15:50):[/b]"))
        assertTrue(restored, restored.contains("好家伙，浙里张口就aoe地域黑。"))
    }

    /** 本来就带 quote 的楼层：只补楼号，正文一个字符都不动 */
    @Test
    fun standardQuoteOnlyGetsLouNumber() {
        QuoteRestorer.remember(889445375, 1, "<br/>好家伙，这里是哥谭吗")
        val content = "[quote][pid=889445375,48010897,1]Reply[/pid] [b]Post by [uid=8790377]素年已逝[/uid] " +
                "(2026-11-30 15:45):[/b]<br/><br/>好家伙，这里是哥谭吗[/quote]<br/><br/>好家伙，浙里张口就aoe地域黑。"
        val restored = QuoteRestorer.restore(content)!!

        assertTrue(restored, restored.contains("[uid=8790377]素年已逝[/uid] (1 楼, 2026-11-30 15:45):[/b]"))
        assertTrue(restored, restored.endsWith("好家伙，浙里张口就aoe地域黑。"))
        assertTrue(restored, restored.contains("好家伙，这里是哥谭吗[/quote]"))
    }

    /** 楼号不能因为重复渲染被叠成「1 楼, 1 楼」 */
    @Test
    fun louNumberIsIdempotent() {
        QuoteRestorer.remember(889445375, 1, "好家伙，这里是哥谭吗")
        val content = "[quote][pid=889445375,48010897,1]Reply[/pid] [b]Post by [uid=8790377]素年已逝[/uid] " +
                "(2026-11-30 15:45):[/b]<br/>好家伙，这里是哥谭吗[/quote]"
        val once = QuoteRestorer.restore(content)!!
        val twice = QuoteRestorer.restore(once)!!
        assertEquals(once, twice)
        assertEquals(1, Regex("1 楼").findAll(twice).count())
    }

    /** 被引用楼自己也是「回复」，摘正文时要把它的引用部分剥掉，避免引用里套引用 */
    @Test
    fun nestedReplyBodyIsStripped() {
        // 10 楼自己引用了 1 楼
        QuoteRestorer.remember(889445375, 1, "<br/>好家伙，这里是哥谭吗")
        QuoteRestorer.remember(
            889445688, 10,
            "[b]Reply to [pid=889445375,48010897,1]Reply[/pid] Post by [uid=8790377]素年已逝[/uid] " +
                    "(2026-11-30 15:45)这栋楼的住户拟人程度这么高吗？[/b]"
        )
        val content = "[b]Reply to [pid=889445688,48010897,1]Reply[/pid] Post by [uid=65508867]有夜[/uid] " +
                "(2026-11-30 15:48)[/b]<br/>确实"
        val restored = QuoteRestorer.restore(content)!!

        assertTrue(restored, restored.contains("这栋楼的住户拟人程度这么高吗？"))
        // 不应把 10 楼对 1 楼的引用也搬进来
        assertFalse(restored, restored.contains("好家伙，这里是哥谭吗"))
    }

    /** 超长被引用楼按 250 字截断，且不留半个标签 */
    @Test
    fun longBodyIsClipped() {
        val long = "[url=https://example.com]链接[/url]" + "字".repeat(400)
        QuoteRestorer.remember(1, 2, long)
        val content = "[b]Reply to [pid=1,2,1]Reply[/pid] Post by [uid=3]某人[/uid] (2026-01-01)[/b]<br/>短回复"
        val restored = QuoteRestorer.restore(content)!!

        assertTrue(restored, restored.contains("……"))
        assertTrue(restored, restored.length < 400)
        // 截断不能把 [url=…] 切成半个标签
        assertEquals(
            Regex("\\[url=").findAll(restored).count(),
            Regex("\\[/url]").findAll(restored).count()
        )
    }

    /** 没补上的被引用楼要报给上层，补上的不该再报，否则会反复反查 */
    @Test
    fun unresolvedPidIsReportedForBackfill() {
        rememberShopFloor()
        QuoteRestorer.remember(889445889, 19, "<br/>想到是东北又不奇怪了")

        val missing = mutableMapOf<Int, Int>()
        val hit = "[b]Reply to [pid=889445688,48010897,1]Reply[/pid] Post by [uid=65508867]有夜[/uid] " +
                "(2026-11-30 15:48)[/b]<br/>确实"
        QuoteRestorer.restore(hit, missing)
        assertTrue(missing.isEmpty())

        val miss = "[b]Reply to [pid=889447457,48010897,2]Reply[/pid] Post by [uid=3415810]Gseal[/uid] " +
                "(2026-11-30 16:02)[/b]<br/>不是反驳你"
        QuoteRestorer.restore(miss, missing)
        // 值取引用头的第三段：被引用楼在第 2 页，反查按页取整页才能拿到真实楼号
        assertEquals(mapOf(889447457 to 2), missing)
    }

    /** 标准 quote 头拿不到被引用楼时同样要报（否则永远补不出楼号） */
    @Test
    fun standardQuoteWithoutEntryIsReported() {
        val missing = mutableMapOf<Int, Int>()
        val content = "[quote][pid=889447457,48010897,2]Reply[/pid] [b]Post by [uid=3415810]Gseal[/uid] " +
                "(2026-11-30 16:02):[/b]<br/>我感觉楼上应该是没怎么长期吃过药吧[/quote]<br/>怎么可能"
        QuoteRestorer.restore(content, missing)
        assertEquals(mapOf(889447457 to 2), missing)
    }
}
