package gov.anzong.androidnga.account

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 请求账号归属判定。
 *
 * 这条判定的实际作用只有一个：切号之后回来的旧结果不许上屏、更不许写进新账号的库。
 * 所以"没锁定过"必须判 false —— 宁可少显示一次，也不能把上一个账号的数据落到当前账号。
 */
class RequestSessionTest {

    @Test
    fun unlockedSessionRejectsEverything() {
        val session = RequestSession()
        assertFalse(session.isCurrent("61422772"))
        assertFalse(session.isCurrent(AccountDataScope.GUEST))
    }

    @Test
    fun sameAccountIsAccepted() {
        val session = RequestSession()
        session.begin("61422772")
        assertTrue(session.isCurrent("61422772"))
    }

    @Test
    fun switchedAccountIsRejected() {
        val session = RequestSession()
        session.begin("61422772")
        assertFalse(session.isCurrent("10000001"))
    }

    @Test
    fun guestIsTrackedLikeAnyOtherAccount() {
        val session = RequestSession()
        session.begin(AccountDataScope.GUEST)
        assertTrue(session.isCurrent(AccountDataScope.GUEST))
        assertFalse(session.isCurrent("61422772"))
    }

    @Test
    fun laterSessionStartsRejectEarlierAccount() {
        val session = RequestSession()
        session.begin("61422772")
        session.begin("10000001")
        assertFalse(session.isCurrent("61422772"))
        assertTrue(session.isCurrent("10000001"))
    }

    @Test
    fun clearMakesSessionRejectEverythingAgain() {
        val session = RequestSession()
        session.begin("61422772")
        session.clear()
        assertFalse(session.isCurrent("61422772"))
    }
}
