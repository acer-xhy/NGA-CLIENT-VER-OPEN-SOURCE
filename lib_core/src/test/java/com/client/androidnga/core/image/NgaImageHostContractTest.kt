package com.client.androidnga.core.image

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 图床规则的契约测试。
 *
 * 这里断言的不是"常量等于某个字面量"（那种测试改常量时只会跟着一起改，挡不住人），
 * 而是几条一旦写错就会静默失效的**结构约束**：
 * - 附件基址必须不带协议头，否则调用方拼 `http://` 时会变成 `http://https://...`；
 * - 表情必须走另一台主机，`img.nga.cn` 对该路径返回 404；
 * - img9 只能明文 HTTP，改成 https 会拿到 NGA 自己的 404 页。
 */
class NgaImageHostContractTest {

    @Test
    fun attachBaseViewHasNoSchemePrefix() {
        assertFalse(
            "附件基址不能带协议头，拼接方自己会加 http://",
            NgaImageHost.ATTACH_BASE_VIEW.contains("://"),
        )
    }

    @Test
    fun attachBaseViewIsHostPlusAttachmentsPath() {
        assertEquals(
            NgaImageHost.ATTACH_HOST + "/attachments",
            NgaImageHost.ATTACH_BASE_VIEW,
        )
    }

    @Test
    fun emoticonHostIsNotAttachHost() {
        assertFalse(
            "表情路径只有 img4 提供，img.nga.cn 对该路径 404，两台主机不能合并",
            NgaImageHost.ICON_HOST == NgaImageHost.ATTACH_HOST,
        )
    }

    @Test
    fun iconBaseUrlPointsAtEmoticonHost() {
        assertTrue(
            NgaImageHost.ICON_BASE_URL.contains(NgaImageHost.ICON_HOST),
        )
    }

    @Test
    fun img9StaysPlainHttp() {
        assertTrue(
            "img9 的 https 会稳定返回 404 页，只允许 http",
            NgaImageHost.IMG9_BASE_URL.startsWith("http://"),
        )
        assertFalse(NgaImageHost.IMG9_BASE_URL.startsWith("https://"))
    }
}
