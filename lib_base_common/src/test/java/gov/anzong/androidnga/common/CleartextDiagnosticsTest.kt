package gov.anzong.androidnga.common

import gov.anzong.androidnga.common.util.CleartextDiagnostics
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.UnknownServiceException

/**
 * 明文拦截的识别逻辑，决定埋点会不会漏记或者滥记。
 */
class CleartextDiagnosticsTest {

    @Test
    fun `okhttp 直接抛出的明文异常能认出来`() {
        val e = UnknownServiceException(
            "CLEARTEXT communication to img.nga.cn not permitted by network security policy"
        )
        assertTrue(CleartextDiagnostics.isCleartextBlocked(e))
    }

    @Test
    fun `包在多层 cause 里也能认出来`() {
        val root = IOException(
            "CLEARTEXT communication to nga.donews.com not permitted by network security policy"
        )
        val wrapped = RuntimeException("upload failed", IOException("image load failed", root))
        assertTrue(CleartextDiagnostics.isCleartextBlocked(wrapped))
    }

    @Test
    fun `glide 的 IO 异常文案同样命中`() {
        val e = RuntimeException(
            "Failed to load resource",
            IOException("Cleartext HTTP traffic to img9.nga.cn not permitted")
        )
        assertTrue(CleartextDiagnostics.isCleartextBlocked(e))
    }

    @Test
    fun `普通网络失败不记`() {
        assertFalse(CleartextDiagnostics.isCleartextBlocked(IOException("timeout")))
        assertFalse(CleartextDiagnostics.isCleartextBlocked(RuntimeException("canceled")))
    }

    @Test
    fun `空值不记`() {
        assertFalse(CleartextDiagnostics.isCleartextBlocked(null as Throwable?))
        assertFalse(CleartextDiagnostics.isCleartextBlocked(null as String?))
        assertFalse(CleartextDiagnostics.isCleartextBlocked(""))
    }

    @Test
    fun `webview 的错误描述按字符串重载判断`() {
        assertTrue(CleartextDiagnostics.isCleartextBlocked("net::ERR_CLEARTEXT_NOT_PERMITTED"))
        assertFalse(CleartextDiagnostics.isCleartextBlocked("net::ERR_NAME_NOT_RESOLVED"))
    }
}
