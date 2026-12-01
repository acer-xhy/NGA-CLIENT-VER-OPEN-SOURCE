package com.client.androidnga.core.parse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThreadInfoAppParseTest {

    @Test
    fun parse() {
        val rawDataWithAppApi = ClassLoader.getSystemResource("tem.json").readText()
        val threadInfo = ThreadInfoAppParse.parse(rawDataWithAppApi)

        assertNotNull(threadInfo)
        assertNotNull(threadInfo!!.pageInfo)
        assertEquals(10001, threadInfo.pageInfo!!.tid)
        assertEquals("test subject", threadInfo.pageInfo!!.subject)
        assertEquals("tester", threadInfo.pageInfo!!.author)
        assertEquals(1, threadInfo.totalRows)
        assertEquals(1, threadInfo.postInfoList.size)

        val post = threadInfo.postInfoList[0]
        assertEquals(10001, post.pid)
        assertEquals(10001, post.tid)
        assertEquals(-7, post.fid)
        assertEquals("tester", post.author)
        assertEquals(12345, post.authorId)
        assertEquals("test content", post.rawContent)
        assertEquals("test subject", post.subject)
        assertTrue(post.isThreadAuthor)
        assertNull(post.formatHtml)
    }

    /**
     * app_api 的 `attches` 是数组，元素结构与 JSON 直出的 `attachs` 一致。
     *
     * 这里同时把 `vote_good` 一起钉住：早先兼容模式既没读附件也没读赞，
     * 表现为正文图片全丢、楼层赞数恒为 0，两个毛病同源。
     */
    @Test
    fun parseScoreAndAttachments() {
        val json = """
            {
              "attachPrefix": "https://img.nga.cn/attachments/",
              "code": 0, "currentPage": 1, "fid": -7, "forum_bit": 0,
              "forum_name": "网事杂谈", "hot_post": "", "html_head_extra": "",
              "is_forum_admin": 0, "msg": "", "perPage": 20,
              "result": [
                {
                  "alterinfo": "", "comment_to_id": "", "content": "第一楼没有附件",
                  "lou": 0, "pid": 20001, "postdate": "2026-11-28 17:11",
                  "subject": "带附件的帖子", "tid": 20000, "vote": "",
                  "vote_good": 0, "vote_bad": 0,
                  "attches": ""
                },
                {
                  "alterinfo": "", "comment_to_id": "", "content": "第二楼有附件",
                  "lou": 1, "pid": 20002, "postdate": "2026-11-28 17:14",
                  "subject": "带附件的帖子", "tid": 20000, "vote": "",
                  "vote_good": 627, "vote_bad": 2,
                  "attches": [
                    {"attachurl": "mon_202611/28/a.jpg", "thumb": "56", "type": "img", "name": "a.jpg"},
                    {"attachurl": "mon_202611/28/b.jpg", "thumb": "120", "type": "img", "name": "b.jpg"}
                  ]
                }
              ],
              "tauthor": "tester", "tauthorid": 12345, "tmisc_bit1": 0,
              "totalPage": 1, "tsubject": "带附件的帖子", "vrows": 2
            }
        """.trimIndent()

        val threadInfo = ThreadInfoAppParse.parse(json)
        assertNotNull(threadInfo)

        val posts = threadInfo!!.postInfoList
        assertEquals(2, posts.size)

        // 空字符串的 attches 不能抛异常，也不该产出附件
        assertEquals(0, posts[0].score)
        assertTrue(posts[0].attachInfo.isEmpty())

        // 赞数取自 vote_good
        assertEquals(627, posts[1].score)

        // 附件要完整落到 attachInfo，且带上下发的主机
        assertEquals(2, posts[1].attachInfo.size)
        assertEquals("mon_202611/28/a.jpg", posts[1].attachInfo[0].attachUrl)
        assertEquals("56", posts[1].attachInfo[0].thumb)
        assertEquals("img.nga.cn", posts[1].attachInfo[0].attachmentHost)
        assertEquals("mon_202611/28/b.jpg", posts[1].attachInfo[1].attachUrl)
    }
}
