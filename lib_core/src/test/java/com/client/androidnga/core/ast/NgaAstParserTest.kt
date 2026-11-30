package com.client.androidnga.core.ast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NgaAstParserTest {

    @Test
    fun plainTextAndBreak() {
        val document = NgaAstParser.parse("hello<br/>world")
        assertEquals(3, document.nodes.size)
        assertEquals("hello", (document.nodes[0] as NgaNode.Text).text)
        assertTrue(document.nodes[1] is NgaNode.Break)
        assertEquals("world", (document.nodes[2] as NgaNode.Text).text)
    }

    @Test
    fun boldAndSticker() {
        val document = NgaAstParser.parse("[b]bold[/b] [s:a2:笑]")
        val bold = document.nodes.firstTag("b")
        assertEquals("bold", (bold.children.single() as NgaNode.Text).text)
        assertTrue(document.nodes.any { it is NgaNode.Sticker && it.name == "a2:笑" })
    }

    @Test
    fun stickerWithoutSPrefix() {
        val document = NgaAstParser.parse("[ac:笑哭]text")
        assertTrue(document.nodes.any { it is NgaNode.Sticker && it.name == "ac:笑哭" })
    }

    @Test
    fun quoteWithPidAndUser() {
        val document = NgaAstParser.parse(
            "[quote][pid=1,2,1]Reply[/pid] [b]Post by [uid=3]User[/uid] (2026-01-01):[/b]<br/>hello[/quote]"
        )
        val quote = document.nodes.firstTag("quote")
        val pid = quote.children.firstTag("pid")
        assertEquals("1,2,1", pid.attributes["pid"])
        val bold = quote.children.firstTag("b")
        val uid = bold.children.firstTag("uid")
        assertEquals("3", uid.attributes["uid"])
        assertTrue(quote.children.any { it is NgaNode.Break })
    }

    @Test
    fun tableTd1AndSpanAttributes() {
        val document = NgaAstParser.parse(
            "[table][tr][td1]A[/td][td rowspan=2 colspan=3]B[/td][/tr][/table]"
        )
        val table = document.nodes.firstTag("table")
        val row = table.children.firstTag("tr")
        val cells = row.children.filterIsInstance<NgaNode.Tagged>().filter { it.tag == "td" }
        assertEquals(2, cells.size)
        assertEquals(listOf("1"), cells[0].flags)
        assertEquals("2", cells[1].attributes["rowspan"])
        assertEquals("3", cells[1].attributes["colspan"])
    }

    @Test
    fun unclosedQuoteDoesNotLoseContent() {
        val document = NgaAstParser.parse("[quote]hello")
        val quote = document.nodes.firstTag("quote")
        assertEquals("hello", (quote.children.single() as NgaNode.Text).text)
    }

    @Test
    fun numericBracketIsPlainText() {
        val document = NgaAstParser.parse("[1003][url=https://example.com]link[/url]")
        assertEquals("[1003]", (document.nodes[0] as NgaNode.Text).text)
        val url = document.nodes.firstTag("url")
        assertEquals("https://example.com", url.attributes["href"])
    }

    @Test
    fun strayKnownCloseTagIsDropped() {
        val document = NgaAstParser.parse("hello[/quote]")
        assertEquals(1, document.nodes.size)
        assertEquals("hello", (document.nodes[0] as NgaNode.Text).text)
    }

    @Test
    fun imageAndMedia() {
        val document = NgaAstParser.parse("[img]./mon_202611/27/x.jpg[/img][flash=video]https://example.com/v.mp4[/flash]")
        val image = document.nodes[0] as NgaNode.Image
        assertEquals("./mon_202611/27/x.jpg", image.url)
        val media = document.nodes[1] as NgaNode.Media
        assertEquals(MediaKind.VIDEO, media.kind)
        assertEquals("https://example.com/v.mp4", media.url)
    }

    @Test
    fun localImageSchemesAreImages() {
        val file = NgaAstParser.parse("[img]file:///android_asset/x.png[/img]")
        assertEquals("file:///android_asset/x.png", (file.nodes[0] as NgaNode.Image).url)
        val content = NgaAstParser.parse("[img]content://media/1/2.jpg[/img]")
        assertEquals("content://media/1/2.jpg", (content.nodes[0] as NgaNode.Image).url)
    }

    @Test
    fun alignSizeCollapseAndDice() {
        val document = NgaAstParser.parse(
            "[align=center][size=150%][b]title[/b][/size][/align] [collapse=剧透]hidden[/collapse] [dice]D100[/dice]"
        )
        val align = document.nodes.firstTag("align")
        assertEquals("center", align.attributes["align"])
        val size = align.children.firstTag("size")
        assertEquals("150%", size.attributes["size"])
        val collapse = document.nodes.firstTag("collapse")
        assertEquals("剧透", collapse.attributes["title"])
        val dice = document.nodes.firstTag("dice")
        assertEquals("D100", (dice.children.single() as NgaNode.Text).text)
    }

    @Test
    fun entityUnescape() {
        val document = NgaAstParser.parse("&amp;#160; &#55357;&#56834;")
        val text = (document.nodes[0] as NgaNode.Text).text
        assertEquals("\u00A0 \uD83D\uDE02", text)
    }

    @Test
    fun mixedCaseAndMaxDepthDoNotCrash() {
        val document = NgaAstParser.parse("[B]x[/b] " + "[b]".repeat(40) + "y" + "[/b]".repeat(40))
        val bold = document.nodes.firstTag("b")
        assertEquals("x", (bold.children.single() as NgaNode.Text).text)

        var depth = 0
        var node: NgaNode? = document.nodes.lastOrNull()
        while (node is NgaNode.Tagged) {
            depth++
            node = node.children.lastOrNull()
        }
        assertTrue(depth <= 32)
    }

    @Test
    fun listItemsKeepTheirText() {
        val closed = NgaAstParser.parse("[list][*]第一项[/*][*]第二项[/*][/list]")
        val items = closed.nodes.firstTag("list").children
            .filterIsInstance<NgaNode.Tagged>()
            .filter { it.tag == "*" }
        assertEquals(2, items.size)
        assertTrue(items.all { it.children.isNotEmpty() })

        val open = NgaAstParser.parse("[list][*]第一项[*]第二项[/list]")
        val openItems = open.nodes.firstTag("list").children
            .filterIsInstance<NgaNode.Tagged>()
            .filter { it.tag == "*" }
        assertEquals(2, openItems.size)
        assertEquals("第一项", (openItems[0].children.single() as NgaNode.Text).text)
        assertEquals("第二项", (openItems[1].children.single() as NgaNode.Text).text)
    }

    @Test
    fun blankInputReturnsEmptyDocument() {
        assertNotNull(NgaAstParser.parse(null))
        assertTrue(NgaAstParser.parse("").nodes.isEmpty())
    }

    @Test
    fun unclosedImageKeepsFollowingText() {
        val document = NgaAstParser.parse("[img]./x.jpg\nnext")
        val image = document.nodes.firstTag("img")
        assertEquals("./x.jpg", (image.children[0] as NgaNode.Text).text)
        assertTrue(image.children.any { it is NgaNode.Break })
        assertEquals("next", (image.children.last() as NgaNode.Text).text)
    }

    private fun List<NgaNode>.firstTag(tag: String): NgaNode.Tagged {
        val node = firstOrNull { it is NgaNode.Tagged && it.tag == tag }
        assertNotNull("missing tag: $tag", node)
        return node as NgaNode.Tagged
    }
}
