package com.client.androidnga.core.parse

import com.client.androidnga.core.image.NgaImageHost
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * `parseAttachHost` 的行为契约。
 *
 * 这个函数的作用是把服务端给的 `_ATTACH_BASE_VIEW` / `attachPrefix` 归一成纯域名。
 * 它**不做**退役域名到现役域名的映射——服务端给什么域名就沿用哪个，这是当前既定行为，
 * 下面的用例把它锁住，避免有人顺手加映射却没验证老附件在新主机上是否还在。
 */
class ThreadInfoParseAttachHostTest {

    @Test
    fun nullOrBlankFallsBackToDefaultHost() {
        assertEquals(NgaImageHost.ATTACH_HOST, ThreadInfoParse.parseAttachHost(null))
        assertEquals(NgaImageHost.ATTACH_HOST, ThreadInfoParse.parseAttachHost(""))
        assertEquals(NgaImageHost.ATTACH_HOST, ThreadInfoParse.parseAttachHost("   "))
    }

    @Test
    fun bareHostAndPathKeepsHostOnly() {
        assertEquals("img.nga.cn", ThreadInfoParse.parseAttachHost("img.nga.cn/attachments"))
    }

    @Test
    fun schemeIsStripped() {
        assertEquals(
            "img.nga.cn",
            ThreadInfoParse.parseAttachHost("https://img.nga.cn/attachments"),
        )
        assertEquals(
            "img.nga.cn",
            ThreadInfoParse.parseAttachHost("http://img.nga.cn/attachments"),
        )
    }

    @Test
    fun protocolRelativeUrlIsHandled() {
        assertEquals(
            "img.nga.cn",
            ThreadInfoParse.parseAttachHost("//img.nga.cn/attachments"),
        )
    }

    @Test
    fun retiredHostIsKeptAsIsNotRemapped() {
        // 既定行为：只取域名，不映射回现役主机。改这个行为前要先验证老附件是否仍可取。
        assertEquals(
            "img.nga.178.com",
            ThreadInfoParse.parseAttachHost("img.nga.178.com/attachments"),
        )
        assertEquals(
            "img.ngacn.cc",
            ThreadInfoParse.parseAttachHost("https://img.ngacn.cc/attachments"),
        )
    }
}
