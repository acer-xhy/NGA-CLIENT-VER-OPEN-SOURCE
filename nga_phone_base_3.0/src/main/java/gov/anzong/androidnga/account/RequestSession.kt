package gov.anzong.androidnga.account

/**
 * 一次加载会话的账号归属快照。
 *
 * 网络请求是异步的，用户完全可能在结果回来之前切换账号。切号之后回来的结果有两个危害：
 * 一是显示到已经属于另一个账号的页面上；二是被 `ArticleBrowseStore` 写进**新账号**的缓存库，
 * 造成持久的数据串号。后者比前者严重得多，因为刷新页面也不会自己好。
 *
 * 这里只负责判断"账号变了没有"，成本是一次字符串比较。
 *
 * **刻意不做的部分**：同一账号内的并发竞态（例如下拉刷新后旧请求覆盖新内容）。
 * 现有回调对象是复用的成员字段，没有携带"这次请求发起于第几代"的通道，
 * 要做得改一遍回调接口签名，收益（同账号内的短窗口覆盖）与风险不成比例。
 * 真要做，应该连其他请求入口（列表、消息、角标）一起改，而不是只改正文这一处。
 */
class RequestSession {

    private var uid: String = ""

    /**
     * 标记一次会话开始，锁定当时的账号。
     *
     * 同一批并行请求（进帖时的缓存 + 网络）共用这一次 begin，
     * 否则先发的那一路会被后发的那一路判成过期。
     */
    fun begin(currentUid: String) {
        uid = currentUid
    }

    /** 结果回来时判断是否仍是同一个账号。没有 begin 过的一律不认。 */
    fun isCurrent(currentUid: String): Boolean {
        return uid.isNotEmpty() && uid == currentUid
    }

    fun clear() {
        uid = ""
    }
}
