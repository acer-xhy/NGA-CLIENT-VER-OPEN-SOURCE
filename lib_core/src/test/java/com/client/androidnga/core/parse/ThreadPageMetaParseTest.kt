package com.client.androidnga.core.parse

import com.alibaba.fastjson2.JSON
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/**
 * read.php 那一份 JSON 解析出来的页信息，除了缓存校验用的版本信号（lastmodify/lastpost/__ROWS），
 * 还得带上列表展示要用的作者与时间，否则「我的缓存」列表里发帖人、最后回复人两栏是空的。
 */
class ThreadPageMetaParseTest {

    private fun buildRaw(): String {
        val inner = """
            {"__T":{"tid":10002,"fid":7,"authorid":12345,"author":"发帖人甲",
            "lastposter":"最后回复乙","postdate":1795930252,"replies":21,
            "subject":"测试主题","lastmodify":1795933983,"lastpost":1795933547,
            "this_visit_rows":22,"type":0,"topic_misc":""},
            "__ROWS":1,"__R__ROWS":0,"__R__ROWS_PAGE":20,"__U":{},"__R":{}}
        """.trimIndent().replace("\n", "")
        return JSON.toJSONString(mapOf("data" to inner))
    }

    @Test
    fun parsePageInfoKeepsAuthorAndLastPoster() {
        val info = ThreadInfoParse.parse(buildRaw(), null)
        assertNotNull(info)
        val pageInfo = info!!.pageInfo
        assertNotNull(pageInfo)
        assertEquals("发帖人甲", pageInfo!!.author)
        assertEquals("最后回复乙", pageInfo.lastPoster)
        assertEquals(1795930252, pageInfo.postDate)
        assertEquals(12345, pageInfo.authorId)
        assertEquals(21, pageInfo.replies)
        assertEquals("测试主题", pageInfo.subject)
    }
}
