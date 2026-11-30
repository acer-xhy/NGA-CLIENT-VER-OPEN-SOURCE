package gov.anzong.androidnga.ui.ast

import androidx.compose.ui.graphics.toArgb
import com.client.androidnga.core.data.html.AttachmentData
import com.client.androidnga.core.data.model.ThreadPostInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
            // [h] / [item] 在 WebView 里都转成 <b>，[comment] 只展示内部内容
            "[h]x[/h]", "[item]x[/item]", "[comment]x[/comment]", "[hip]x[/hip]",
        )
        cases.forEach { raw ->
            assertNotNull("应支持: $raw", NgaAstRenderPolicy.parseIfSupported(post(raw)))
        }
    }

    @Test
    fun layoutCapabilityUnsupportedTagsFallBack() {
        val tags = listOf(
            // CSS 引擎 / 字体族 / 浮动绕排 / 未实现的容器
            "style", "font", "l", "r", "fixsize", "randomblock", "album",
            "bili", "bilibili", "crypt", "customachieve", "_mnga", "_divider",
            "vote", "attach", "cnarmory"
        )
        tags.forEach { tag ->
            val raw = "[$tag]x[/$tag]"
            assertNull("应回退: $raw", NgaAstRenderPolicy.parsePostIfSupported(post(raw)))
        }
    }

    @Test
    fun subjectAndAlterInfoDoNotForceFallback() {
        // subject 对应 WebView 模板里的 div.title，作为标题块一起渲染，不再整楼回退
        val withSubject = NgaAstRenderPolicy.parsePostIfSupported(
            post("[b]x[/b]").apply { subject = "标题" }
        )
        assertNotNull(withSubject)
        assertEquals("标题", withSubject!!.subject)

        // alterInfo 是楼层操作状态码，客户端本来就不渲染，不该影响承接
        assertNotNull(
            NgaAstRenderPolicy.parseIfSupported(
                post("[b]x[/b]").apply { alterInfo = "[A0 0 0 23422131 打捞成功]" }
            )
        )
    }

    @Test
    fun commentsAreParsedInsteadOfFallback() {
        val row = post("[b]x[/b]").apply {
            comments = mutableListOf(
                ThreadPostInfo().apply {
                    author = "评论者"
                    postDate = "2026-11-29 10:00"
                    rawContent = "[b]评论者[/b]2026-11-29 10:00\n评论正文"
                }
            )
        }
        val astPost = NgaAstRenderPolicy.parsePostIfSupported(row)
        assertNotNull(astPost)
        assertEquals(1, astPost!!.comments.size)
        assertEquals("评论者", astPost.comments[0].author)
        assertNotNull(astPost.comments[0].content)
    }

    @Test
    fun attachmentsAreParsedInsteadOfFallback() {
        val row = post("[b]x[/b]").apply {
            attachInfo = listOf(
                AttachmentData().apply {
                    attachUrl = "2026/11/29/a.jpg"
                    attachmentHost = "img.nga.178.com"
                    thumb = "1"
                }
            )
        }
        val astPost = NgaAstRenderPolicy.parsePostIfSupported(row)
        assertNotNull(astPost)
        assertEquals(1, astPost!!.attachments.size)
        assertTrue(astPost.attachments[0].url.endsWith("2026/11/29/a.jpg"))
        assertTrue(astPost.attachments[0].thumbUrl!!.endsWith(".thumb.jpg"))
    }

    @Test
    fun voteIsParsedIntoLines() {
        val row = post("[b]x[/b]").apply { vote = "type~1~1~选项甲~_1~10,5~2~选项乙~_2~7,3" }
        val astPost = NgaAstRenderPolicy.parsePostIfSupported(row)
        assertNotNull(astPost)
        val lines = astPost!!.vote?.lines.orEmpty()
        assertTrue(lines.isNotEmpty())
        assertTrue(lines.any { it.contains("选项甲") && it.contains("10人") })
        assertTrue(lines.any { it.contains("选项乙") && it.contains("7人") })
    }

    @Test
    fun commentRowStillFallsBack() {
        // 楼中楼展开后的独立楼层走 WebView，避免和楼中楼块重复渲染
        assertNull(NgaAstRenderPolicy.parseIfSupported(post("[b]x[/b]").apply { isComment = true }))
    }

    @Test
    fun rowspanTableFallsBack() {
        val raw = "[table][tr][td rowspan=2]跨行[/td][td]右[/td][/tr][tr][td]下[/td][/tr][/table]"
        assertNull(NgaAstRenderPolicy.parseIfSupported(post(raw)))
    }

    @Test
    fun colspanTableIsAccepted() {
        val raw = "[table][tr][td colspan=2 width=100]跨列[/td][/tr][/table]"
        assertNotNull(NgaAstRenderPolicy.parseIfSupported(post(raw)))
    }

    @Test
    fun nestedTableFallsBack() {
        val raw = "[table][tr][td][table][tr][td]内层[/td][/tr][/table][/td][/tr][/table]"
        assertNull(NgaAstRenderPolicy.parseIfSupported(post(raw)))
    }

    @Test
    fun cssNamedColorsAreComplete() {
        // 浏览器认识的命名色都要认识，否则同一楼层两种渲染颜色不一致；CSS4 共 148 个
        assertEquals(148, NgaAstCssColors.namedColors.size)
        assertNotNull(NgaAstCssColors.parse("red"))
        assertNotNull(NgaAstCssColors.parse("RebeccaPurple"))
        assertNull(NgaAstCssColors.parse("不是颜色"))
    }

    @Test
    fun hexColorIsParsedInCssOrder() {
        // CSS 是 RGB 在前、alpha 在后；Android 的 #aarrggbb 正好相反，不能直接用框架解析
        assertEquals(0xFF3181F4.toInt(), NgaAstCssColors.parse("#3181f4")!!.toArgb())
        assertEquals(0xFFFF0000.toInt(), NgaAstCssColors.parse("#f00")!!.toArgb())
        assertEquals(0x80FF0000.toInt(), NgaAstCssColors.parse("#ff000080")!!.toArgb())
        assertNull(NgaAstCssColors.parse("#12345"))
    }

    @Test
    fun rgbFunctionIsParsed() {
        assertEquals(0xFFFF0000.toInt(), NgaAstCssColors.parse("rgb(255,0,0)")!!.toArgb())
        assertEquals(0x8000FF00.toInt(), NgaAstCssColors.parse("rgba(0,255,0,0.5)")!!.toArgb())
        assertNull(NgaAstCssColors.parse("rgb(a,b,c)"))
    }

    @Test
    fun tableCellAttributesAreNormalized() {
        // [td30] 只有宽度，[td colspan2 width30] 是空格分隔写法，两种都要归一成 attributes
        val document = com.client.androidnga.core.ast.NgaAstParser
            .parse("[table][tr][td30]a[/td][td colspan2 width30]b[/td][/tr][/table]")
        val table = document.nodes.filterIsInstance<com.client.androidnga.core.ast.NgaNode.Tagged>()
            .first { it.tag == "table" }
        val row = (table.children.first() as com.client.androidnga.core.ast.NgaNode.Tagged)
        val cells = row.children.filterIsInstance<com.client.androidnga.core.ast.NgaNode.Tagged>()
        assertEquals("30", cells[0].attributes["width"])
        assertEquals("2", cells[1].attributes["colspan"])
        assertEquals("30", cells[1].attributes["width"])
    }

    @Test
    fun floatTagsFallBack() {
        assertNull(NgaAstRenderPolicy.parseIfSupported(post("[l][img]https://a.com/a.png[/img][/l]文字")))
        assertNull(NgaAstRenderPolicy.parseIfSupported(post("[r]文字[/r]")))
    }

    @Test
    fun fontTagFallsBack() {
        assertNull(NgaAstRenderPolicy.parseIfSupported(post("[font=楷体]文字[/font]")))
    }

    @Test
    fun sizeUsesPercentSemantics() {
        // [size=150] 在 WebView 里是 font-size:150%，也就是 24px 的 1.5 倍，不是 150sp
        val document = com.client.androidnga.core.ast.NgaAstParser.parse("[size=150]大字号[/size]")
        val node = document.nodes.filterIsInstance<com.client.androidnga.core.ast.NgaNode.Tagged>()
            .first { it.tag == "size" }
        assertEquals("150", node.attributes["size"])
        assertFalse(document.nodes.isEmpty())
    }

    private fun post(raw: String): ThreadPostInfo {
        return ThreadPostInfo().apply {
            formatHtml = "<html>rendered</html>"
            rawContent = raw
        }
    }
}
