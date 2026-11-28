package gov.anzong.androidnga.ui.ast

import com.client.androidnga.core.data.model.ThreadPostInfo
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class NgaAstRenderPolicyTest {

    @Test
    fun simplePostIsSupported() {
        val row = post("[b]bold[/b] [quote]quote[/quote]")
        assertNotNull(NgaAstRenderPolicy.parseIfSupported(row))
    }

    @Test
    fun unsupportedSignatureFallsBack() {
        val row = post("[b]bold[/b]").apply { signature = "[cnarmory 风暴之鳞 含头三十公分]签名[/cnarmory]" }
        assertNull(NgaAstRenderPolicy.parseIfSupported(row))
    }

    @Test
    fun supportedSignatureIsAttached() {
        val row = post("[b]bold[/b]").apply {
            signature = "签名第一行<br/>[collapse=展开][img]sign.png[/img][/collapse]"
        }
        val astPost = NgaAstRenderPolicy.parsePostIfSupported(row)
        assertNotNull(astPost)
        assertNotNull(astPost?.signature)
    }

    @Test
    fun commentPostFallsBack() {
        val row = post("[b]bold[/b]").apply { comments = mutableListOf(ThreadPostInfo()) }
        assertNull(NgaAstRenderPolicy.parseIfSupported(row))
    }

    @Test
    fun unsupportedStyleFallsBack() {
        val row = post("[style margin 2]text[/style]")
        assertNull(NgaAstRenderPolicy.parseIfSupported(row))
    }

    @Test
    fun unknownTagWithCloseFallsBack() {
        val row = post("[cnarmory 风暴之鳞 含头三十公分]text[/cnarmory]")
        assertNull(NgaAstRenderPolicy.parseIfSupported(row))
    }

    @Test
    fun plainRawWithoutHtmlFallsBack() {
        assertNull(NgaAstRenderPolicy.parseIfSupported(ThreadPostInfo().apply { rawContent = "plain" }))
    }

    private fun post(raw: String): ThreadPostInfo {
        return ThreadPostInfo().apply {
            formatHtml = "<html>rendered</html>"
            rawContent = raw
        }
    }
}
