package gov.anzong.androidnga.core.decode

import com.client.androidnga.core.data.html.HtmlData
import com.client.androidnga.core.image.NgaImageHost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 解码器产出的媒体地址必须落在现役图床主机上。
 *
 * 背景：图床域名迁过两次（`img*.ngacn.cc` → `img*.nga.178.com` → `img*.nga.cn`），
 * 而 `img.nga.178.com` 现在已经停止解析（NXDOMAIN），`img.ngacn.cc` 会 302 到它。
 * 也就是说任何仍然拼出这两个老域名的解码路径，产出的都是注定打不开的地址。
 *
 * 这里锁的是"产出地址"而不是"某一行代码"：以后无论再迁几次域名，
 * 只要这两组用例还绿，媒体地址就还在能用的主机上。
 */
class ImageHostInDecoderTest {

    private val basic = ForumBasicDecoder()
    private val vote = ForumVoteDecoder()

    private fun htmlData(host: String?) = HtmlData("").apply { attachmentHost = host }

    @Test
    fun audioTagUsesCurrentHost() {
        val out = basic.decode("[flash=audio]./2026/11/29/voice.mp3[/flash]", htmlData(null))
        assertTrue("音频地址应使用现役主机\n$out", out.contains("://${NgaImageHost.ATTACH_HOST}/attachments"))
        assertFalse("音频地址不应再指向 img.ngacn.cc\n$out", out.contains("img.ngacn.cc"))
        assertFalse("音频地址不应再指向 img.nga.178.com\n$out", out.contains("178.com"))
    }

    @Test
    fun videoTagUsesCurrentHost() {
        val out = basic.decode("[flash=video]./2026/11/29/clip.mp4[/flash]", htmlData(null))
        assertTrue("视频地址应使用现役主机\n$out", out.contains("://${NgaImageHost.ATTACH_HOST}/attachments"))
        assertFalse(out.contains("178.com"))
        assertFalse(out.contains("http://null"))
    }

    @Test
    fun nullHtmlDataFallsBackInsteadOfProducingNullHost() {
        val out = basic.decode("[flash=video]./a.mp4[/flash]", null)
        assertFalse("htmlData 为 null 时不能拼出 http://null\n$out", out.contains("http://null"))
        assertTrue(out.contains(NgaImageHost.ATTACH_HOST))
    }

    @Test
    fun literalNullAndBlankHostFallBack() {
        // 服务端 / 旧缓存里出现过字面量 "null" 和空白串，这两种都要退回现役主机
        listOf("null", "", "   ").forEach { bad ->
            val out = basic.decode("[flash=audio]./a.mp3[/flash]", htmlData(bad))
            assertTrue("attachmentHost=\"$bad\" 时应退回现役主机\n$out", out.contains(NgaImageHost.ATTACH_HOST))
            assertFalse("attachmentHost=\"$bad\" 时不能拼出 http://null\n$out", out.contains("://null"))
        }
    }

    @Test
    fun serverProvidedHostIsStillHonoured() {
        // 服务端给了主机就沿用（退役域名也不在这儿映射），这条是当前既定行为
        val out = basic.decode("[flash=audio]./a.mp3[/flash]", htmlData("img8.nga.cn"))
        assertTrue("应沿用服务端给的附件主机\n$out", out.contains("img8.nga.cn"))
    }

    @Test
    fun voteCoverUsesCurrentHost() {
        val input = "[comment game_title_image][style border-radius 0.3 width 50 src ./2026/11/29/cover.jpg]" +
            "[/style][/comment game_title_image]"
        val out = vote.decode(input, htmlData(null))
        assertEquals(
            "投票封面应指向现役主机",
            true,
            out.contains("https://${NgaImageHost.ATTACH_HOST}/attachments"),
        )
        assertFalse("投票封面不应再指向 img.nga.178.com\n$out", out.contains("178.com"))
    }
}
