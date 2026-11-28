package gov.anzong.androidnga.db.cache

import com.client.androidnga.core.data.model.ThreadInfo
import gov.anzong.androidnga.account.AccountDataScope
import sp.phone.param.ArticleListParam

/**
 * 帖子详情的本地数据源。
 *
 * 数据流固定为「网络 → 库 → 界面」，在线和离线读的是同一份：
 * 1. 正常整页浏览：写 cache_page 的「整帖第 page 页」，楼层也写进对应的页
 * 2. 只看楼主 / 只看某人：独立页面、完全走网络，不读也不写这个库
 * 3. 阅读进度直接写在同一张 cache_topic 上，不再单开 progress 库
 */
object ArticleBrowseStore {

    /** 整帖页每页 20 楼 */
    private const val PAGE_SIZE = 20

    /**
     * 落库。图片全部是 URL 字符串，不存二进制。
     *
     * 返回值只表示「这一页写没写进去」：
     * - false：pid 定位、搜索片段、只看某人只走网络，不写库
     * - true：正常整帖页已经写进库
     * 写库过程中的异常不吞，直接抛给调用方——上层只认库里这一份，写失败就该报错，
     * 不能拿网络数据顶替，否则在线/离线会变成两套数据。
     */
    fun persist(param: ArticleListParam, data: ThreadInfo?): Boolean {
        if (data == null) {
            return false
        }
        val tid = param.tid
        val page = param.page
        if (tid == 0 || page <= 0) {
            return false
        }
        // 按 pid 定位、搜索结果拿到的都是片段；只看某人是独立页面，完全走网络
        if (param.pid != 0 || param.searchPost != 0 || param.authorId != 0) {
            return false
        }
        val pageInfo = data.pageInfo ?: return false
        val posts = data.postInfoList
        if (posts.isEmpty()) {
            return false
        }
        val pageCount = if (data.totalRows > 0) {
            (data.totalRows + PAGE_SIZE - 1) / PAGE_SIZE
        } else {
            0
        }
        // 只有拿到「完整整页」才做删除比对：中间页应有 20 条，末页不满 20 条也算完整；
        // 返回条数偏少的中间页（截断/半页）只入库，不标任何旧楼为已删除。
        val fullPage = posts.size >= PAGE_SIZE || (pageCount > 0 && page >= pageCount)
        // 一次落库固定一个 uid：写库过程中切号也不会把这一页写到另一个账号
        val uid = AccountDataScope.currentUid()
        CacheDatabase.getInstance().cacheDao().savePage(
            CacheEntityMapper.toTopicEntity(pageInfo, pageCount, uid = uid),
            CacheEntityMapper.toPageEntity(tid, page, data, uid),
            CacheEntityMapper.toPostEntities(tid, page, posts, uid),
            fullPage
        )
        return true
    }

    /** 从库里还原一整页；没有这一页时返回 null。 */
    fun load(tid: Int, page: Int): ThreadInfo? {
        if (tid == 0 || page <= 0) {
            return null
        }
        return runCatching {
            val uid = AccountDataScope.currentUid()
            val dao = CacheDatabase.getInstance().cacheDao()
            val pageEntity = dao.loadPage(uid, tid, page) ?: return@runCatching null
            val posts = dao.loadPosts(uid, tid, page)
            if (posts.isEmpty()) {
                return@runCatching null
            }
            CacheEntityMapper.toThreadInfo(dao.loadTopic(uid, tid), pageEntity, posts)
        }.getOrNull()
    }

    /** 用户主动缓存某帖时，把浏览留存的行升级成「我的缓存」 */
    fun markCached(tid: Int) {
        if (tid == 0) {
            return
        }
        val uid = AccountDataScope.currentUid()
        runCatching { CacheDatabase.getInstance().cacheDao().markCached(uid, tid) }
    }
}
