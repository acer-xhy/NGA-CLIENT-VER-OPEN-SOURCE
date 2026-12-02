package com.client.androidnga.core.parse

import com.alibaba.fastjson2.JSON
import com.client.androidnga.core.data.bean.ThreadBean
import com.client.androidnga.core.data.model.ThreadBasicInfo
import com.client.androidnga.core.data.model.ThreadPostInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 热点回复（`hotreply`）只挂在 0 楼，网页版渲染在正文之后。
 *
 * 这里只测解析这一段，不走 [ThreadInfoParse.parse] 全链路：那条路会调
 * `HtmlConvertFactory`，它初始化时要读 assets，纯 JVM 跑不起来。
 *
 * 盯三件事：
 * 1. `hotreply` 能解析成楼层对象，与普通楼层同构（作者、正文都在）；
 * 2. 它是 0 楼的附属块，不参与分页与楼号；
 * 3. 单条缺资料只丢这一条，不能把整块搞挂。
 */
class ThreadInfoParseHotReplyTest {

    private fun user(uid: Int, name: String): String =
        JSON.toJSONString(
            mapOf(
                "uid" to uid,
                "username" to name,
                "memberid" to "0",
                "postnum" to "10",
                "rvrc" to "10",
                "avatar" to "",
            )
        )

    private fun buildRaw(hotreply: String?): String {
        val hotField = if (hotreply == null) "" else ""","hotreply":$hotreply"""
        return """
            {"__T":{"tid":10002,"fid":7,"authorid":100,"author":"楼主","postdate":1795930252,
            "replies":5,"subject":"主题","lastmodify":0,"lastpost":0,"this_visit_rows":2,"type":0,"topic_misc":""},
            "__ROWS":2,"__R__ROWS":2,"__R__ROWS_PAGE":20,
            "__U":{"100":${JSON.toJSONString(user(100, "楼主"))},
            "200":${JSON.toJSONString(user(200, "回复者甲"))},
            "300":${JSON.toJSONString(user(300, "回复者乙"))},
            "__GROUPS":"{\"0\":{\"0\":\"学徒\"}}"},
            "__R":{"0":{"pid":0,"tid":10002,"fid":7,"authorid":100,"lou":0,"subject":"","content":"楼主正文","postdate":"2026-12-01 10:00","score":1$hotField},
            "1":{"pid":101,"tid":10002,"fid":7,"authorid":200,"lou":1,"subject":"","content":"普通一楼","postdate":"2026-12-01 10:01","score":1}}}
        """.trimIndent().replace("\n", "")
    }

    private fun parseReplies(hotreply: String?): List<ThreadPostInfo> {
        val parser = ThreadInfoParse()
        parser.threadBean = JSON.parseObject(buildRaw(hotreply), ThreadBean::class.java)
        val hot = parser.threadBean!!.__R["0"]?.hotreply
        assertNotNull("0 楼应当解析出 hotreply", hot)
        return parser.parseHotReplies(
            hot!!,
            ThreadBasicInfo().apply { attachHost = "img.nga.cn" },
            mutableMapOf(),
        )
    }

    @Test
    fun parseHotRepliesKeepsAuthorAndContent() {
        val hot = """
            {"0":{"pid":201,"tid":10002,"fid":7,"authorid":200,"lou":3,"content":"高赞回复一","postdate":"2026-12-01 11:00","score":30},
            "1":{"pid":202,"tid":10002,"fid":7,"authorid":300,"lou":4,"content":"高赞回复二","postdate":"2026-12-01 11:01","score":20}}
        """.trimIndent().replace("\n", "")

        val replies = parseReplies(hot)
        assertEquals(2, replies.size)
        assertEquals(201, replies[0].pid)
        assertEquals("回复者甲", replies[0].author)
        assertEquals("高赞回复一", replies[0].rawContent)
        assertEquals(30, replies[0].score)
        assertEquals("回复者乙", replies[1].author)
    }

    @Test
    fun hotReplyBelongsToFloorZeroOnly() {
        val hot = """{"0":{"pid":201,"tid":10002,"fid":7,"authorid":200,"lou":3,"content":"只挂0楼","postdate":"2026-12-01 11:00","score":30}}"""
        val parser = ThreadInfoParse()
        parser.threadBean = JSON.parseObject(buildRaw(hot), ThreadBean::class.java)
        val rows = parser.threadBean!!.__R
        assertTrue(rows["0"]!!.hotreply!!.isNotEmpty())
        // 普通楼层不带这个字段
        assertTrue(rows["1"]!!.hotreply == null)
    }

    @Test
    fun brokenHotReplyIsDropped() {
        // authorid 在 __U 里不存在，单条丢弃而不是抛异常
        val hot = """{"0":{"pid":203,"tid":10002,"fid":7,"authorid":9999,"lou":5,"content":"孤儿回复","postdate":"2026-12-01 11:02","score":5}}"""
        val replies = parseReplies(hot)
        assertTrue(replies.isEmpty())
    }

    @Test
    fun hotReplyCarriesNoOwnSizeTable() {
        // 热评渲染在 0 楼的 sink 下，自己那份尺寸表没人读；
        // 填了只会随 hotRepliesJson 白白序列化一遍，所以解析时不再赋给它
        val hot = """{"0":{"pid":201,"tid":10002,"fid":7,"authorid":200,"lou":3,"content":"带图 [img]./mon_202611/28/-4qiozQ68-beydK2bT1kSg0-sg.jpg[/img]","postdate":"2026-12-01 11:00","score":30}}"""
        val replies = parseReplies(hot)
        assertEquals(1, replies.size)
        assertTrue(
            "热评不应再持有自己的尺寸表，尺寸由宿主楼层合并",
            replies[0].imageSizes.isEmpty()
        )
    }
}
