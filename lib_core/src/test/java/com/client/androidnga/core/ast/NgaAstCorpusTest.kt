package com.client.androidnga.core.ast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 全类型模拟语料回归。
 *
 * 这里不依赖真实 NGA 数据，而是把解析器可能产出的节点类型、常见组合和异常输入
 * 各放一份；新增标签或修改解析逻辑时，先保证这组语料仍能完整解析。
 */
class NgaAstCorpusTest {

    @Test
    fun allSupportedNodeKindsCanBeParsed() {
        val corpus = listOf(
            "纯文本\n第二行<br/>第三行",
            "[b]B[/b][i]I[/i][u]U[/u][del]D[/del]",
            "[color=red]红[/color][color=#1677FF]蓝[/color][size=6]大[/size][size=150%]百分[/size]",
            "[align=center]居中[/align][align=right]右[/align]",
            "[quote][pid=1,2,1]Reply[/pid][b]Post by [uid=3]User[/uid]:[/b]<br/>引用[/quote]",
            "[quote]外层[quote]内层[/quote]外层[/quote]",
            "[s:ac:笑哭][s:a2:笑][ac:哭][s:ng:doge][s:pst:开心][s:dt:ROLL][s:pg:满分]",
            "[@某人][uid=123]用户[/uid][tid=456]主题[/tid][pid=789,456,1]楼层[/pid]",
            "[url]https://example.com[/url][url=https://example.com/a?b=1]带参数[/url][link=https://example.com/c]link[/link]",
            "[img]https://example.com/a.png[/img][img]//example.com/b.png[/img]",
            "[flash=video]https://example.com/a.mp4[/flash][video]https://example.com/b.mp4[/video][audio]https://example.com/c.mp3[/audio]",
            "[collapse=展开]折叠[b]内容[/b][/collapse]",
            "[list][*]第一项[/*][*]第二项[/*][/list][list=1][*]一[/*][/list]",
            "[code]val x = 1\nprintln(x)[/code]",
            "[table][tr][td1]A[/td1][td2 colspan=2]B[/td2][/tr][tr][td rowspan=2]C[/td][td]D[/td][/tr][/table]",
            "[dice]1d100[/dice][hr]",
            "[font=serif]未知字体[/font][cnarmory 风暴之鳞 含头三十公分]角色[/cnarmory]",
        )

        corpus.forEach { raw ->
            val document = NgaAstParser.parse(raw)
            assertTrue("解析结果不应为空: $raw", document.nodes.isNotEmpty())
        }

        val tags = mutableSetOf<String>()
        corpus.forEach { raw ->
            walk(NgaAstParser.parse(raw).nodes).forEach { node ->
                if (node is NgaNode.Tagged) tags.add(node.tag)
            }
        }
        val expectedTags = setOf(
            "b", "i", "u", "del", "color", "size", "align", "quote", "pid", "uid",
            "url", "link", "collapse", "list", "*", "code", "table", "tr", "td",
            "dice", "font", "cnarmory"
        )
        assertTrue("缺少标签: ${expectedTags - tags}", tags.containsAll(expectedTags))

        val document = NgaAstParser.parse(corpus.joinToString("\n"))
        val nodes = walk(document.nodes).toList()
        assertTrue(nodes.any { it is NgaNode.Sticker })
        assertTrue(nodes.any { it is NgaNode.Mention })
        assertTrue(nodes.any { it is NgaNode.Image })
        assertTrue(nodes.any { it is NgaNode.Media && it.kind == MediaKind.VIDEO })
        assertTrue(nodes.any { it is NgaNode.Media && it.kind == MediaKind.AUDIO })
        assertTrue(nodes.any { it is NgaNode.Break })
    }

    @Test
    fun stickerPrefixesArePreservedForRenderer() {
        val cases = mapOf(
            "[s:ac:笑哭]" to "ac:笑哭",
            "[ac:笑哭]" to "ac:笑哭",
            "[s:a2:笑]" to "a2:笑",
            "[s:ng:doge]" to "ng:doge",
            "[s:pst:开心]" to "pst:开心",
            "[s:dt:ROLL]" to "dt:ROLL",
            "[s:pg:满分]" to "pg:满分",
        )
        cases.forEach { (raw, expected) ->
            val document = NgaAstParser.parse(raw)
            val sticker = walk(document.nodes).filterIsInstance<NgaNode.Sticker>().single()
            assertEquals(expected, sticker.name)
        }
    }

    @Test
    fun malformedCorpusNeverThrowsAndKeepsText() {
        val malformed = listOf(
            "[quote]未闭合引用 [b]粗体",
            "[b]粗体[/i]游离关闭[/unknown]",
            "正文里的 [Q] 和 [1003] 不应被吃掉",
            "[img]这不是图片地址，后面的正文不能变成图片[/img]",
            "[table][tr][td]缺列[/td]",
            "[collapse=没闭合]折叠内容",
            "[url=https://example.com]链接没有闭合",
            "[b]".repeat(100) + "深层" + "[/b]".repeat(100),
        )

        malformed.forEach { raw ->
            val document = NgaAstParser.parse(raw)
            assertTrue("异常输入不应抛空文档: $raw", document.nodes.isNotEmpty())
            val text = flattenText(document.nodes)
            assertTrue("异常输入至少应保留部分正文: $raw -> $text", text.isNotBlank())
        }
    }

    @Test
    fun unknownTagBehaviourIsExplicit() {
        val noClose = NgaAstParser.parse("前[Q]后")
        assertTrue(flattenText(noClose.nodes).contains("[Q]"))

        val withClose = NgaAstParser.parse("[cnarmory 风暴之鳞]角色[/cnarmory]")
        val tagged = walk(withClose.nodes).filterIsInstance<NgaNode.Tagged>()
            .single { it.tag == "cnarmory" }
        assertEquals("角色", flattenText(tagged.children))
    }

    private fun walk(nodes: List<NgaNode>): Sequence<NgaNode> = sequence {
        nodes.forEach { node ->
            yield(node)
            if (node is NgaNode.Tagged) yieldAll(walk(node.children))
        }
    }

    private fun flattenText(nodes: List<NgaNode>): String = buildString {
        walk(nodes).forEach { node ->
            when (node) {
                is NgaNode.Text -> append(node.text)
                is NgaNode.Break -> append('\n')
                is NgaNode.Sticker -> append("[s:${node.name}]")
                is NgaNode.Mention -> append("[@${node.name}]")
                is NgaNode.Image -> append(node.url)
                is NgaNode.Media -> append(node.url)
                is NgaNode.Tagged -> Unit
            }
        }
    }
}
