package com.client.androidnga.core.parse

import com.alibaba.fastjson2.JSON
import com.client.androidnga.core.data.model.ImageDimension
import com.client.androidnga.core.data.model.ThreadPostInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 楼层图片尺寸表的 JSON 往返。
 *
 * 为什么单独立一条：`commentsJson` / `hotRepliesJson` 两列存的是 `ThreadPostInfo` 的整个 JSON，
 * 尺寸表挂在楼层对象上之后会跟着一起序列化。一旦 fastjson2 读不回来（Kotlin data class
 * 没有无参构造、只读属性没有 setter），外层 `runCatching` 会把整列当成解析失败返回 null，
 * 表现就是「楼中楼 / 热点回复整块消失」——这比尺寸丢了严重得多，所以必须先用单测钉住。
 */
class ThreadPostInfoImageSizeJsonTest {

    @Test
    fun `imageSizes survive single post round trip`() {
        val post = ThreadPostInfo().apply {
            pid = 889288359
            tid = 48000422
            rawContent = "[img]./mon_202611/28/-4qiozQ68-beydK2bT1kSg0-sg.jpg[/img]"
            imageSizes = mutableMapOf(
                "./mon_202611/28/-4qiozQ68-beydK2bT1kSg0-sg.jpg" to ImageDimension(576, 1024),
                "https://user-file.nga.cn/16/40/3s/67360902Q1qjsodq41iZjSn8-d3.jpg" to ImageDimension(1080, 2400)
            )
        }

        val restored = JSON.parseObject(JSON.toJSONString(post), ThreadPostInfo::class.java)

        assertEquals(2, restored.imageSizes.size)
        assertEquals(ImageDimension(576, 1024), restored.imageSizes["./mon_202611/28/-4qiozQ68-beydK2bT1kSg0-sg.jpg"])
        assertEquals(ImageDimension(1080, 2400), restored.imageSizes["https://user-file.nga.cn/16/40/3s/67360902Q1qjsodq41iZjSn8-d3.jpg"])
    }

    @Test
    fun `imageSizes survive nested comments round trip`() {
        val comment = ThreadPostInfo().apply {
            pid = 889288360
            rawContent = "[img]./mon_202611/28/-4qiozQ68-bimqZcT3cSk0-zk.jpg[/img]"
            imageSizes = mutableMapOf(
                "./mon_202611/28/-4qiozQ68-bimqZcT3cSk0-zk.jpg" to ImageDimension(720, 1280)
            )
        }
        val post = ThreadPostInfo().apply {
            pid = 889288359
            comments = mutableListOf(comment)
        }

        val restored = JSON.parseObject(JSON.toJSONString(post), ThreadPostInfo::class.java)

        assertEquals(1, restored.comments.size)
        val restoredComment = restored.comments[0]
        assertEquals(ImageDimension(720, 1280), restoredComment.imageSizes["./mon_202611/28/-4qiozQ68-bimqZcT3cSk0-zk.jpg"])
    }

    @Test
    fun `post without imageSizes deserializes to empty table`() {
        val json = """{"pid":1,"tid":2,"rawContent":"plain text"}"""

        val restored = JSON.parseObject(json, ThreadPostInfo::class.java)

        assertNotNull(restored.imageSizes)
        assertTrue(restored.imageSizes.isEmpty())
    }
}
