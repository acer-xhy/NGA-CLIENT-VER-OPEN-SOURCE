package gov.anzong.androidnga.ui.ast

import com.client.androidnga.core.data.html.AttachmentData
import com.client.androidnga.core.data.model.ThreadPostInfo
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class NgaAstRenderPolicyTest {

    @Test
    fun simplePostIsSupported() {
        val row = post("[b]bold[/b] [quote]quote[/quote]")
        assertNotNull(NgaAstRenderPolicy.parseIfSupported(row))
    }

    @Test
    fun unsupportedSignatureFallsBack() {
        val row = post("[b]bold[/b]").apply { signature = "[cnarmory 风暴之鳞 含头三十公分]签名[/cnarmory]" }
        assertNull(NgaAstRenderPolicy.parseIfSupported(row))
    }

    @Test
    fun supportedSignatureIsAttached() {
        val row = post("[b]bold[/b]").apply {
            signature = "签名第一行<br/>[collapse=展开][img]sign.png[/img][/collapse]"
        }
        val astPost = NgaAstRenderPolicy.parsePostIfSupported(row)
        assertNotNull(astPost)
        assertNotNull(astPost?.signature)
    }

    @Test
    fun commentPostFallsBack() {
        val row = post("[b]bold[/b]").apply { comments = mutableListOf(ThreadPostInfo()) }
        assertNull(NgaAstRenderPolicy.parseIfSupported(row))
    }

    @Test
    fun unsupportedStyleFallsBack() {
        val row = post("[style margin 2]text[/style]")
        assertNull(NgaAstRenderPolicy.parseIfSupported(row))
    }

    @Test
    fun unknownTagWithCloseFallsBack() {
        val row = post("[cnarmory 风暴之鳞 含头三十公分]text[/cnarmory]")
        assertNull(NgaAstRenderPolicy.parseIfSupported(row))
    }

    @Test
    fun plainRawWithoutHtmlFallsBack() {
        assertNull(NgaAstRenderPolicy.parseIfSupported(ThreadPostInfo().apply { rawContent = "plain" }))
    }

    @Test
    fun allSupportedTagsAreAccepted() {
        val cases = listOf(
            "[b]x[/b]", "[i]x[/i]", "[u]x[/u]", "[del]x[/del]",
            "[color=red]x[/color]", "[size=6]x[/size]", "[align=center]x[/align]",
            "[quote]x[/quote]", "[collapse=标题]x[/collapse]",
            "[url]https://example.com[/url]", "[link=https://example.com]x[/link]",
            "[uid=1]x[/uid]", "[tid=2]x[/tid]", "[pid=3,2,1]x[/pid]", "[@name]",
            "[dice]1d100[/dice]",
            "[table][tr][td]x[/td][th]y[/th][/tr][/table]",
            "[list][*]x[/*][/list]", "[code]x[/code]",
            "[img]https://example.com/a.png[/img]",
            "[flash=video]https://example.com/a.mp4[/flash]",
            "[video]https://example.com/b.mp4[/video]",
            "[audio]https://example.com/c.mp3[/audio]",
            "[hr]",
        )
        cases.forEach { raw ->
            assertNotNull("应支持: $raw", NgaAstRenderPolicy.parseIfSupported(post(raw)))
        }
    }

    @Test
    fun allUnsupportedTagsFallBack() {
        val tags = listOf(
            "style", "fixsize", "randomblock", "album", "bili", "bilibili",
            "h", "item", "crypt", "customachieve", "_mnga", "_divider",
            "vote", "attach", "comment", "font", "cnarmory"
        )
        tags.forEach { tag ->
            val raw = "[$tag]x[/$tag]"
            assertNull("应回退: $raw", NgaAstRenderPolicy.parseIfSupported(post(raw)))
        }
    }

    @Test
    fun allStructuredFieldsFallBack() {
        assertNull(NgaAstRenderPolicy.parseIfSupported(post("[b]x[/b]").apply { subject = "标题" }))
        assertNull(NgaAstRenderPolicy.parseIfSupported(post("[b]x[/b]").apply { alterInfo = "编辑信息" }))
        assertNull(NgaAstRenderPolicy.parseIfSupported(post("[b]x[/b]").apply { vote = "投票" }))
        assertNull(NgaAstRenderPolicy.parseIfSupported(post("[b]x[/b]").apply { isComment = true }))
        assertNull(NgaAstRenderPolicy.parseIfSupported(post("[b]x[/b]").apply { attachInfo = listOf(AttachmentData()) }))
    }

    private fun post(raw: String): ThreadPostInfo {
        return ThreadPostInfo().apply {
            formatHtml = "<html>rendered</html>"
            rawContent = raw
        }
    }
}
