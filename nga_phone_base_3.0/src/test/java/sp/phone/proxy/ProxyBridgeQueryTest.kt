package sp.phone.proxy

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `ProxyBridge` 的入参白名单。
 *
 * 这个桥会用当前账号的 cookie 去打 nuke.php，所以"什么 query 能进来"本身就是安全边界：
 * 放行了不该放的参数，等于把用户身份借给 WebView 里的任意脚本。
 * 下面的用例一半锁合法形态，一半锁必须拒绝的形态。
 */
class ProxyBridgeQueryTest {

    @Test
    fun voteAndSettleQueriesFromVoteJsAreAllowed() {
        // 与 assets/vote/vote.js 里两处 window.ProxyBridge.postURL(...) 完全一致
        assertTrue(
            ProxyBridge.isAllowedQuery(
                "__lib=vote&raw=3&lite=js&__act=vote&tid=49123456&voteid=1",
            ),
        )
        assertTrue(
            ProxyBridge.isAllowedQuery(
                "__lib=vote&raw=3&lite=js&__act=vote&tid=49123456&voteid=1,3,5",
            ),
        )
        assertTrue(
            ProxyBridge.isAllowedQuery(
                "__lib=vote&raw=3&lite=js&__act=settle&tid=49123456&voteid=2,4",
            ),
        )
    }

    @Test
    fun nullAndEmptyAreRejected() {
        assertFalse(ProxyBridge.isAllowedQuery(null))
        assertFalse(ProxyBridge.isAllowedQuery(""))
    }

    @Test
    fun otherLibrariesAreRejected() {
        // 同一个 nuke.php 上的其它接口不能从这个桥走
        assertFalse(ProxyBridge.isAllowedQuery("__lib=post&action=reply&tid=1"))
        assertFalse(ProxyBridge.isAllowedQuery("__lib=topic_favor&action=add&tid=1"))
        assertFalse(ProxyBridge.isAllowedQuery("__lib=user_option&__act=set&signature=x"))
    }

    @Test
    fun missingOrBrokenPrefixIsRejected() {
        assertFalse(ProxyBridge.isAllowedQuery("raw=3&lite=js&__act=vote&tid=1"))
        assertFalse(ProxyBridge.isAllowedQuery("__lib=VOTE&raw=3"))
        assertFalse(ProxyBridge.isAllowedQuery("x__lib=vote&raw=3"))
        assertFalse(ProxyBridge.isAllowedQuery("__lib=vote"))
    }

    @Test
    fun charactersOutsideQueryAlphabetAreRejected() {
        // 空格、引号、尖括号、反斜杠、换行都不该出现在这两类请求里，
        // 出现即视为有人在拼别的请求，直接拒
        listOf(
            "__lib=vote&raw=3&__act=vote&tid=1&voteid=1 2",
            "__lib=vote&raw=3&__act=vote&tid=1&voteid=1\"><script>",
            "__lib=vote&raw=3&__act=vote&tid=1&voteid=1\nHost: evil",
            "__lib=vote&raw=3&__act=vote&tid=1&voteid=1\\",
        ).forEach { bad ->
            assertFalse("应拒绝：$bad", ProxyBridge.isAllowedQuery(bad))
        }
    }

    @Test
    fun oversizedQueryIsRejected() {
        val prefix = "__lib=vote&raw=3&__act=vote&tid=1&voteid="
        val oversized = prefix + "1".repeat(300)
        assertFalse(ProxyBridge.isAllowedQuery(oversized))
    }
}
