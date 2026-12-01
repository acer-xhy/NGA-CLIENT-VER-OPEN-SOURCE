package com.client.androidnga.core.parse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 网页（HTML）回退通道的附件解析。
 *
 * 背景：`__output=8` 的 JSON 直出会间歇性被截断，截断后走 read.php 网页解析兜底。
 * 网页里正文只有指向附件的相对路径 BBCode，真正的文件清单在行间的
 * `ubbcode.attach.load('postattachN','postcontentN',[...],'pid',...)` 里。
 *
 * 早先这里整块没解析，兜底出来的页面「附件」区消失、正文图片也一起没了——
 * 现象与 JSON 通道漏读 `attachs` 一致，但成因不同，两边都得钉住。
 *
 * 这里只测纯解析（不经过 [ThreadInfoParse]，那条链要 Android Context 读渲染模板）。
 */
class ThreadInfoHtmlParseAttachmentTest {

    private fun script(pid: String, arrayBody: String): String =
        "<script>ubbcode.attach.load('postattach0','postcontent0',[$arrayBody],'$pid','48000422','66737843','1795857115','0')</script>"

    private fun item(url: String): String =
        "{aid:'',url:'$url',name:'${url.substringAfterLast('/')}',type:'img',thumb:'56'," +
            "dscp:'',size:'84',url_utf8_org_name:'temp.jpg'}"

    @Test
    fun scriptArrayIsRestoredByPid() {
        val html = script("0", "${item("mon_202611/28/a.jpg")},${item("mon_202611/28/b.jpg")}")

        val map = ThreadInfoHtmlParse().parseAttachments(html)

        assertEquals("按 pid 建索引", 1, map.size)
        val list = map.getValue(0)
        assertEquals("两段附件都要还原", 2, list.size)
        assertEquals("mon_202611/28/a.jpg", list[0].attachurl)
        assertEquals("mon_202611/28/b.jpg", list[1].attachurl)
        assertEquals("img", list[0].type)
        assertEquals("56", list[0].thumb)
        assertEquals(84, list[0].size)
        assertEquals("a.jpg", list[0].name)
        assertEquals("jpg", list[0].ext)
    }

    @Test
    fun multiplePidsAreSeparated() {
        val html = script("0", item("mon_202611/28/a.jpg")) +
            script("889288359", item("mon_202611/28/c.webp"))

        val map = ThreadInfoHtmlParse().parseAttachments(html)

        assertEquals(2, map.size)
        assertEquals("mon_202611/28/a.jpg", map.getValue(0)[0].attachurl)
        assertEquals("mon_202611/28/c.webp", map.getValue(889288359)[0].attachurl)
    }

    @Test
    fun emptyArrayYieldsNoEntry() {
        // 服务端给空数组时宁可这一楼没有附件，也不要造出一条空记录
        val map = ThreadInfoHtmlParse().parseAttachments(script("0", ""))
        assertTrue(map.isEmpty())
    }

    @Test
    fun malformedLiteralDoesNotThrow() {
        val map = ThreadInfoHtmlParse().parseAttachments(script("0", "{url:},"))
        assertTrue(map.isEmpty())
    }

    @Test
    fun objectWithoutUrlIsSkipped() {
        val map = ThreadInfoHtmlParse().parseAttachments(script("0", "{name:'x.jpg',type:'img'}"))
        assertTrue(map.isEmpty())
    }

    /** 真机上出现过单楼 68 条附件，再放大到 100 条，确认数组不会在中途被收尾 */
    @Test
    fun longArrayIsFullyRestored() {
        val items = (1..100).joinToString(",") { item("mon_202611/28/p$it.jpg") }

        val list = ThreadInfoHtmlParse().parseAttachments(script("889288359", items)).getValue(889288359)

        assertEquals(100, list.size)
        assertEquals("mon_202611/28/p1.jpg", list.first().attachurl)
        assertEquals("mon_202611/28/p100.jpg", list.last().attachurl)
    }

    /** 服务端只要在逗号前后加空格，紧贴式正则就整块失效 */
    @Test
    fun spacesBetweenArgumentsAreTolerated() {
        val html = "<script>ubbcode.attach.load( 'postattach0' , 'postcontent0' ,[ " +
            item("mon_202611/28/a.jpg") + " ] , '0' ,'48000422')</script>"

        val list = ThreadInfoHtmlParse().parseAttachments(html).getValue(0)

        assertEquals(1, list.size)
        assertEquals("mon_202611/28/a.jpg", list[0].attachurl)
    }

    /** 附件名里带括号时，裸字符计数会把数组提前截断，后面的楼层跟着一起丢 */
    @Test
    fun bracketInsideNameDoesNotBreakBoundary() {
        val name = "x(1)]副本.jpg"
        val body = "{aid:'',url:'mon_202611/28/c.jpg',name:'$name',type:'img',thumb:'56'," +
            "dscp:'',size:'84',url_utf8_org_name:'c.jpg'}"
        val html = script("0", body) + script("889288359", item("mon_202611/28/d.jpg"))

        val map = ThreadInfoHtmlParse().parseAttachments(html)

        assertEquals("两个楼都要解析出来", 2, map.size)
        assertEquals(name, map.getValue(0)[0].name)
        assertEquals("mon_202611/28/d.jpg", map.getValue(889288359)[0].attachurl)
    }

    /** 脚本被写成多行（换行、缩进）时边界仍然成立 */
    @Test
    fun newlineInsideCallIsTolerated() {
        val html = "<script>\n  ubbcode.attach.load('postattach0','postcontent0',[\n    " +
            item("mon_202611/28/a.jpg") + "\n  ],'0','48000422')\n</script>"

        assertEquals(1, ThreadInfoHtmlParse().parseAttachments(html).getValue(0).size)
    }

    /** 数组后面没有 pid 参数时跳过这次调用，不能把附件挂到错误的楼上 */
    @Test
    fun callWithoutPidIsSkipped() {
        val html = "<script>ubbcode.attach.load('postattach0','postcontent0',[" +
            item("mon_202611/28/a.jpg") + "])</script>"

        assertTrue(ThreadInfoHtmlParse().parseAttachments(html).isEmpty())
    }
}
