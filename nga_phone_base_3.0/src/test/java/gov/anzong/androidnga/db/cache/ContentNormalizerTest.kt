package gov.anzong.androidnga.db.cache

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 正文比对基准的测试。
 *
 * 背景：之前用 formatHtml 当「这一楼有没有被改过」的基准，但它是按本地配置渲染出来的
 * （夜间模式、图片开关、签名、域名、黑名单），同一楼换个设置就整篇「变了」。
 * 实测 45 行「原数据」里只有 3 行是真的改过。
 */
class ContentNormalizerTest {

    @Test
    fun normalizeUnifiesLineBreaks() {
        val crlf = "第一行\r\n第二行"
        val lf = "第一行\n第二行"
        val cr = "第一行\r第二行"
        assertEquals(ContentNormalizer.normalize(lf), ContentNormalizer.normalize(crlf))
        assertEquals(ContentNormalizer.normalize(lf), ContentNormalizer.normalize(cr))
    }

    @Test
    fun normalizeTrimsTrailingSpacesAndBlankLines() {
        val a = "第一行   \n\n\n第二行\t\n\n"
        val b = "第一行\n\n第二行"
        assertEquals(ContentNormalizer.normalize(b), ContentNormalizer.normalize(a))
    }

    @Test
    fun normalizeRemovesZeroWidthAndNbsp() {
        val a = "第一\u200B行\u00A0结束"
        val b = "第一行 结束"
        assertEquals(ContentNormalizer.normalize(b), ContentNormalizer.normalize(a))
    }

    @Test
    fun normalizeKeepsRealContentChange() {
        val a = "[b]加粗[/b]"
        val b = "不加粗"
        assertNotEquals(ContentNormalizer.normalize(a), ContentNormalizer.normalize(b))
    }

    @Test
    fun normalizeKeepsBbcTagChange() {
        // 标签变了就是正文变了，不做「去掉标签再比」的模糊匹配
        val a = "[b]文字[/b]"
        val b = "文字"
        assertNotEquals(ContentNormalizer.normalize(a), ContentNormalizer.normalize(b))
    }

    @Test
    fun emptyContentReturnsNull() {
        assertNull(ContentNormalizer.normalize(null))
        assertNull(ContentNormalizer.normalize(""))
        assertNull(ContentNormalizer.normalize("   \n\t"))
    }

    @Test
    fun hashIsStableAndWhitespaceInsensitive() {
        val h1 = ContentNormalizer.hash("一行\n二行")
        val h2 = ContentNormalizer.hash("一行  \r\n二行  ")
        assertEquals(h1, h2)
        assertEquals(64, h1!!.length)
    }

    @Test
    fun hashIsNullWhenNoContent() {
        assertNull(ContentNormalizer.hash(null))
    }

    @Test
    fun hashDiffersForDifferentContent() {
        assertNotEquals(ContentNormalizer.hash("旧正文"), ContentNormalizer.hash("新正文"))
    }

    @Test
    fun normalizeDoesNotCollapseMeaningfulSingleNewline() {
        val normalized = ContentNormalizer.normalize("行1\n行2\n行3")
        assertEquals("行1\n行2\n行3", normalized)
        assertTrue(normalized!!.contains("\n"))
    }

    /**
     * 真机实测出来的误报根源：同一条原文，网页通道给 \n，App 通道给 <br/>，
     * 内容一个字不差也会被判成「这一楼被改过」。tid=48003173 第 1 页那 6 处「云端已修改」
     * 全是这一类，所以 <br> 必须和换行等价。
     */
    @Test
    fun breakTagEqualsNewline() {
        val withNewline = "第一行\n第二行"
        assertEquals(
            ContentNormalizer.normalize(withNewline),
            ContentNormalizer.normalize("第一行<br/>第二行")
        )
        assertEquals(
            ContentNormalizer.normalize(withNewline),
            ContentNormalizer.normalize("第一行<BR />第二行")
        )
        assertEquals(
            ContentNormalizer.normalize(withNewline),
            ContentNormalizer.normalize("第一行< br >第二行")
        )
    }

    @Test
    fun breakTagHashEqualsNewlineHash() {
        // 引用块整段都由 <br/> 连起来的真实样本
        val appStyle = "[quote][pid=889327899,48003173,1]Reply[/pid] [b]Post by [uid=39657882]某人[/uid] (2026-11-29 10:02):[/b]<br/><br/>怎么小马老是有这种问题<br/>之前还说苹果微信二选一[/quote]"
        val webStyle = "[quote][pid=889327899,48003173,1]Reply[/pid] [b]Post by [uid=39657882]某人[/uid] (2026-11-29 10:02):[/b]\n\n怎么小马老是有这种问题\n之前还说苹果微信二选一[/quote]"
        assertEquals(ContentNormalizer.hash(appStyle), ContentNormalizer.hash(webStyle))
    }

    @Test
    fun breakTagDoesNotHideRealChange() {
        // 换行归一之后，真改了一个字仍然要判成变了
        assertNotEquals(
            ContentNormalizer.hash("第一行<br/>第二行"),
            ContentNormalizer.hash("第一行\n第二行改了")
        )
    }
}
