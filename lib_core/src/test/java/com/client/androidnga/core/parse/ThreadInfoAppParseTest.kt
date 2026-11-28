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
}
