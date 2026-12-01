package gov.anzong.androidnga.ui.ast

import com.client.androidnga.core.image.NgaImageHost
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 正文图相对路径必须落到附件图床。
 *
 * 回归的是「老帖正文图片全部空白」：`./mon_xxx/a.jpg` 曾被拼成
 * `https://bbs.nga.cn/mon_xxx/a.jpg`（主站没有这个路径，404），
 * 正确地址是 `http://img.nga.cn/attachments/mon_xxx/a.jpg`。
 */
class NgaAstImageUrlTest {

    private val attachBase = "http://${NgaImageHost.ATTACH_HOST}/attachments"

    @Test
    fun dotSlashAttachPathGoesToAttachHost() {
        assertEquals(
            "$attachBase/mon_202611/28/a.jpg",
            resolveImageUrl("./mon_202611/28/a.jpg"),
        )
    }

    @Test
    fun bareAttachPathGoesToAttachHost() {
        assertEquals(
            "$attachBase/mon_202611/28/a.jpg",
            resolveImageUrl("mon_202611/28/a.jpg"),
        )
    }

    @Test
    fun attachmentsPrefixedPathIsNotDoubled() {
        assertEquals(
            "$attachBase/mon_202611/28/a.jpg",
            resolveImageUrl("attachments/mon_202611/28/a.jpg"),
        )
        assertEquals(
            "$attachBase/mon_202611/28/a.jpg",
            resolveImageUrl("/attachments/mon_202611/28/a.jpg"),
        )
    }

    @Test
    fun absoluteUrlIsKept() {
        val url = "https://example.com/a.jpg"
        assertEquals(url, resolveImageUrl(url))
    }
}
