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
        // 页容量以服务端为准（__R__ROWS_PAGE），拿不到才退回 20
        val capacity = if (data.pageCapacity > 0) data.pageCapacity else PAGE_SIZE
        val totalRows = data.totalRows
        val pageCount = if (data.rowsTrusted && totalRows > 0) {
            (totalRows + capacity - 1) / capacity
        } else {
            0
        }
        // 服务端说这一页返回了几条，和我们解析出来的条数对不上说明解析丢行，那种情况不做删除判定
        val returnedRows = if (data.returnedRows > 0) data.returnedRows else posts.size
        // 删除判定要三个前提同时成立：
        // 1. totalRows 可信（JSON 直出 / app_api，网页估算值不算）
        // 2. 页码在真实页数范围内
        // 3. 解析没丢行
        // 满足后按 lou 区间算缺口，不再要求「本页必须满 20 条」——缺楼的页本来就只有 18/19 条
        val canJudgeDeletion = data.rowsTrusted && totalRows > 0 && pageCount > 0 &&
                page <= pageCount && posts.size == returnedRows
        // 一次落库固定一个 uid：写库过程中切号也不会把这一页写到另一个账号
        val uid = AccountDataScope.currentUid()
        // 浏览一页就等同缓存这一页：索引按「已缓存」写，列表排序、更新检查、
        // 逐页核对都用同一套逻辑，不再区分「主动缓存」和「浏览留存」两条路径
        CacheDatabase.getInstance().cacheDao().savePage(
            CacheEntityMapper.toTopicEntity(
                pageInfo,
                pageCount,
                isCached = true,
                uid = uid,
                remoteRows = if (data.rowsTrusted) totalRows else 0,
                pageCapacity = capacity
            ),
            CacheEntityMapper.toPageEntity(tid, page, data, uid),
            CacheEntityMapper.toPostEntities(tid, page, posts, uid),
            canJudgeDeletion
        )
        CacheSyncLog.recordBrowse(
            tid = tid,
            page = page,
            totalRows = totalRows,
            capacity = capacity,
            returnedRows = returnedRows,
            parsedRows = posts.size,
            rowsTrusted = data.rowsTrusted,
            judgeDeletion = canJudgeDeletion,
            lastModify = pageInfo.lastModify,
            lastPost = pageInfo.lastPost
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
