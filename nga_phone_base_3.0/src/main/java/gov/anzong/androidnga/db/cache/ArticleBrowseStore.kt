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

    /** 一次落库的结果，除了「写没写进去」，还要告诉调用方这一页是不是首次写入 */
    enum class PersistOutcome {
        /** 不该入这个库（片段、只看某人、参数不完整等），什么都没写 */
        SKIPPED,

        /** 这一页此前库里没有，本次是首次完整写入 */
        INSERTED,

        /** 这一页库里已有旧数据，本次是覆盖/合并写入 */
        UPDATED,
    }

    /**
     * 落库。图片全部是 URL 字符串，不存二进制。
     *
     * 返回值只表示「这一页写没写进去」：
     * - false：pid 定位、搜索片段、只看某人只走网络，不写库
     * - true：正常整帖页已经写进库
     * 写库过程中的异常不吞，直接抛给调用方——上层只认库里这一份，写失败就该报错，
     * 不能拿网络数据顶替，否则在线/离线会变成两套数据。
     */
    fun persist(param: ArticleListParam, data: ThreadInfo?): Boolean =
        persistWithOutcome(param, data) != PersistOutcome.SKIPPED

    /**
     * 落库并回报结果。与 [persist] 的区别只是多返回「首次写入 / 覆盖写入」，
     * 让调用方在首次写入时可以直接用内存数据，省掉「写完再读回来」那一趟。
     *
     * 这里返回的 INSERTED 是可依赖的：判断与写入在同一个事务里完成（见 [CacheDao.savePage]），
     * 不存在「判断时没有、写入时已被别人写进去」的窗口。
     */
    fun persistWithOutcome(param: ArticleListParam, data: ThreadInfo?): PersistOutcome {
        if (data == null) {
            return PersistOutcome.SKIPPED
        }
        val tid = param.tid
        val page = param.page
        if (tid == 0 || page <= 0) {
            return PersistOutcome.SKIPPED
        }
        // 按 pid 定位、搜索结果拿到的都是片段；只看某人是独立页面，完全走网络
        if (param.pid != 0 || param.searchPost != 0 || param.authorId != 0) {
            return PersistOutcome.SKIPPED
        }
        val pageInfo = data.pageInfo ?: return PersistOutcome.SKIPPED
        val posts = data.postInfoList
        if (posts.isEmpty()) {
            return PersistOutcome.SKIPPED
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
        val inserted = CacheDatabase.getInstance().cacheDao().savePage(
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
        return if (inserted) PersistOutcome.INSERTED else PersistOutcome.UPDATED
    }

    /** 从库里还原的一页，附带这一页写入本地的时间，用来判断缓存还新不新 */
    data class CachedPage(val info: ThreadInfo, val cachedAt: Long)

    /** 从库里还原一整页；没有这一页时返回 null。 */
    fun load(tid: Int, page: Int): ThreadInfo? = loadWithTime(tid, page)?.info

    /** 同 [load]，额外把这一页的缓存时间带出来 */
    fun loadWithTime(tid: Int, page: Int): CachedPage? {
        if (tid == 0 || page <= 0) {
            return null
        }
        val traced = PerfTrace.enabled()
        val start = if (traced) PerfTrace.now() else 0L
        return runCatching {
            val uid = AccountDataScope.currentUid()
            val dao = CacheDatabase.getInstance().cacheDao()
            val pageEntity = dao.loadPage(uid, tid, page) ?: return@runCatching null
            // 时间点一到就算成毫秒，别留到最后统一回算（那样几段会被压到最后挤在一起）
            val afterPage = if (traced) PerfTrace.now() else 0L
            val pageMs = if (traced) (afterPage - start) / 1_000_000.0 else 0.0
            val posts = dao.loadPosts(uid, tid, page)
            val afterPosts = if (traced) PerfTrace.now() else 0L
            val postsMs = if (traced) (afterPosts - afterPage) / 1_000_000.0 else 0.0
            if (posts.isEmpty()) {
                return@runCatching null
            }
            val detectStart = if (traced) PerfTrace.now() else 0L
            val info = CacheEntityMapper.toThreadInfo(dao.loadTopic(uid, tid), pageEntity, posts)
            if (traced) {
                val mapMs = PerfTrace.msSince(detectStart)
                val totalMs = PerfTrace.msSince(start)
                // 三段拆开看：page 元信息查询 / 楼层查询 / 实体转模型（含列表反序列化）
                PerfTrace.markMs("cache.sql.page", pageMs, tid, page)
                PerfTrace.markMs("cache.sql.posts", postsMs, tid, page)
                PerfTrace.markMs("cache.map", mapMs, tid, page)
                PerfTrace.markMs("cache.total", totalMs, tid, page)
            }
            CachedPage(info, pageEntity.cachedAt)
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

    /**
     * 按 pid 反查回来的整页落库。
     *
     * 反查请求是按 pid 发的，但服务端返回的是「这个 pid 所在的整页」，页码由调用方按 lou 算好传进来；
     * 落库复用正常浏览那一套 [persistWithOutcome]，所以这一页之后就是普通缓存页，
     * 翻到它不会再请求网络，逐页核对、删楼比对也都照常参与。
     *
     * 不直接复用请求里的 param，是因为「按 pid 定位」的 param 会被判定为片段而跳过落库。
     */
    fun persistFetchedPage(tid: Int, page: Int, data: ThreadInfo?): PersistOutcome {
        if (tid == 0 || page <= 0) {
            return PersistOutcome.SKIPPED
        }
        val param = ArticleListParam().apply {
            this.tid = tid
            this.page = page
        }
        return persistWithOutcome(param, data)
    }
}
