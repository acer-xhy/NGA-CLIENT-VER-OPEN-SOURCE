package gov.anzong.androidnga.db.cache

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction

/**
 * 缓存库的读写入口。
 *
 * 所有查询都必须带 uid。账号隔离后同一个 tid 在不同账号下各有一份缓存索引、
 * 页元信息和楼层正文，任何不带 uid 的读写都会串号。
 */
@Dao
interface CacheDao {

    /**
     * 我的缓存列表：当前账号下所有落过库的帖子。
     *
     * 浏览一页和主动缓存一页走的是同一套落库逻辑（见 [ArticleBrowseStore.persist]），
     * 都按「已缓存」入库，所以这里只按最近写入时间倒序，不再按 isCached 分组。
     */
    @Query("SELECT * FROM cache_topic WHERE uid = :uid ORDER BY updatedAt DESC")
    fun loadTopics(uid: String): List<CacheTopicEntity>

    @Query("SELECT * FROM cache_topic WHERE uid = :uid AND tid = :tid")
    fun loadTopic(uid: String, tid: Int): CacheTopicEntity?

    /**
     * 把老数据缺的「发帖人」补回来。
     *
     * 早期浏览入库只写了 tid / 主题 / 回复数，`__T` 里的 author 没落库，列表里发帖人那栏是空的。
     * 发帖人就是已缓存楼层里 lou 最小的那一楼的作者（主楼），这里只补空值，跑多少次都一样。
     */
    @Query(
        "UPDATE cache_topic SET author = " +
                "(SELECT p.author FROM cache_post p " +
                "WHERE p.uid = cache_topic.uid AND p.tid = cache_topic.tid " +
                "ORDER BY p.page ASC, p.lou ASC LIMIT 1) " +
                "WHERE uid = :uid AND (author IS NULL OR author = '')"
    )
    fun backfillTopicAuthor(uid: String)

    /**
     * 把老数据缺的「最后回复人」补回来。
     *
     * 只在整帖最后一页确实缓存过时补：拿最后一页最后那一楼的作者。
     * 没缓存到结尾就查不到真正的最后回复人，宁可留空也不拿中间某楼冒充。
     */
    @Query(
        "UPDATE cache_topic SET lastPoster = " +
                "(SELECT p.author FROM cache_post p " +
                "WHERE p.uid = cache_topic.uid AND p.tid = cache_topic.tid " +
                "ORDER BY p.page DESC, p.lou DESC LIMIT 1) " +
                "WHERE uid = :uid AND (lastPoster IS NULL OR lastPoster = '') " +
                "AND (SELECT MAX(p.page) FROM cache_post p " +
                "WHERE p.uid = cache_topic.uid AND p.tid = cache_topic.tid) = pageCount"
    )
    fun backfillTopicLastPoster(uid: String)

    /** 列表页批量取阅读进度，一次查完，避免逐条查库 */
    @Query("SELECT * FROM cache_topic WHERE uid = :uid AND tid IN (:tids)")
    fun loadTopicsByTids(uid: String, tids: List<Int>): List<CacheTopicEntity>

    /** 某帖已缓存的整帖页，按页码升序，天然是数字序 */
    @Query("SELECT * FROM cache_page WHERE uid = :uid AND tid = :tid ORDER BY page ASC")
    fun loadPages(uid: String, tid: Int): List<CachePageEntity>

    /** 整帖第 N 页 */
    @Query("SELECT * FROM cache_page WHERE uid = :uid AND tid = :tid AND page = :page")
    fun loadPage(uid: String, tid: Int, page: Int): CachePageEntity?

    @Query("SELECT * FROM cache_post WHERE uid = :uid AND tid = :tid AND page = :page ORDER BY lou ASC")
    fun loadPosts(uid: String, tid: Int, page: Int): List<CachePostEntity>

    /**
     * 某帖本地实际缓存了多少楼。
     *
     * 注意别拿 cache_topic.remoteRows 当这个数：那是服务端给的楼层位置总数，
     * 一个帖只缓存了前两页时它照样是 45，拿它当「本地有多少」会把缺页藏起来。
     */
    @Query("SELECT COUNT(*) FROM cache_post WHERE uid = :uid AND tid = :tid")
    fun countPosts(uid: String, tid: Int): Int

    /**
     * 按 pid 批量取已有楼层，用于「只增不减」的字段合并。
     *
     * 必须带 tid：主楼的 pid 在服务端恒为 0，不带 tid 时会把别的帖子的主楼当成「这一楼的历史数据」，
     * 正文一变就把别帖的正文写进 previousHtml。
     */
    @Query("SELECT * FROM cache_post WHERE uid = :uid AND tid = :tid AND pid IN (:pids)")
    fun loadPostsByPid(uid: String, tid: Int, pids: List<Int>): List<CachePostEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertTopic(topic: CacheTopicEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertPages(pages: List<CachePageEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertPosts(posts: List<CachePostEntity>)

    @Query("DELETE FROM cache_post WHERE uid = :uid AND tid = :tid")
    fun deletePostsByTopic(uid: String, tid: Int)

    /** 缓存管理里的「清理帖子数据」：楼层正文、页信息、帖子索引（含阅读进度）一起清空 */
    @Query("DELETE FROM cache_post")
    fun clearAllPosts(): Int

    @Query("DELETE FROM cache_page")
    fun clearAllPages(): Int

    @Query("DELETE FROM cache_topic")
    fun clearAllTopics(): Int

    /**
     * 清空缓存库里的全部帖子数据，三张表一次清完。
     *
     * 楼层存在帖子索引上（阅读进度也挂在 cache_topic），只清 cache_post 会留下
     * 「缓存列表还在、点进去是空页」的半截状态，所以清理入口一律走这一个事务。
     * 不按 uid 过滤：这是整库清理，同一台设备上所有账号的帖子数据都会被清掉。
     */
    @Transaction
    fun clearAllTopicData(): Int {
        val posts = clearAllPosts()
        clearAllPages()
        clearAllTopics()
        return posts
    }

    @Query("DELETE FROM cache_page WHERE uid = :uid AND tid = :tid")
    fun deletePagesByTopic(uid: String, tid: Int)

    @Query("DELETE FROM cache_topic WHERE uid = :uid AND tid = :tid")
    fun deleteTopic(uid: String, tid: Int)

    /**
     * 写入一页：三张表在同一事务里完成。
     *
     * 账号由 topic/page/posts 自带的 uid 决定，调用方要在同一账号下构造这三个对象；
     * 事务内部不会再去读「当前活动账号」，避免写一半时被切号改掉归属。
     *
     * 关键约定是「只增不减」：
     * - 楼层行永远不删，正文/图片也只会被新值或旧值兜住，不会被空值冲掉；
     *   服务端删楼后本地仍留全文，只在界面上标注「云端已删除」
     * - 同一 pid 再次出现时按 [CacheEntityMerger] 合并，空值不覆盖旧值，图片 URL 取并集；
     *   正文被云端改过时，旧正文会留到 previousHtml 里，界面在新数据旁标注「原数据」
     * - 唯一真正删除的入口是 [removeTopic]，只由用户手动删除缓存触发
     *
     * @param markDeleted 是否比对「删除」。true 的语义是：
     *                    拿本次返回的 lou 列表当准，库里此前入库、这次却没返回的那个 lou 才标 remoteDeleted；
     *                    本次新写进去的楼层不会被标。
     *                    普通浏览、逐页核对传 true；批量缓存的首次完整写入传 false（冻结语义，不做差异判定）。
     * @return 这一页此前在库里不存在（本次是首次写入）时返回 true。
     *         判断与写入在同一个事务里完成，调用方据此可以放心跳过「写库后再读回」。
     */
    @Transaction
    fun savePage(
        topic: CacheTopicEntity,
        page: CachePageEntity,
        posts: List<CachePostEntity>,
        markDeleted: Boolean = true
    ): Boolean {
        val uid = topic.uid
        val existedPage = loadPage(uid, page.tid, page.page) != null
        upsertTopic(CacheEntityMerger.mergeTopic(loadTopic(uid, topic.tid), topic))
        upsertPages(listOf(CacheEntityMerger.mergePage(loadPage(uid, page.tid, page.page), page)))
        if (posts.isNotEmpty()) {
            val oldPosts = loadPostsByPid(uid, page.tid, posts.map { it.pid }).associateBy { it.pid }
            upsertPosts(posts.map { CacheEntityMerger.mergePost(oldPosts[it.pid], it) })
            if (markDeleted) {
                // 先 upsert 再比对：本次写入的 pid 已在列表里，NOT IN 只会命中「此前入库、本次缺席」的旧行。
                // 判定口径是 lou 区间：这一页本该覆盖 louStart..louEnd，返回里缺了哪个 lou，
                // 对应的旧行就是「服务端已经没有了」。不再要求「本页必须满 20 条」——
                // 实测真实帖子里缺楼的页只有 18/19 条，按满 20 条判断会整页跳过比对，导致漏标。
                markMissingDeletedByLou(uid, page.tid, page.page, posts.map { it.lou })
            }
        }
        return !existedPage
    }

    /**
     * 把「这一页 lou 区间里应该有、这一次却没返回」的楼层标成「云端已不存在」。
     *
     * 与上一版按 pid 比对的区别：
     * - 旧版按 pid 比对，必须整页 20 条才敢用；遇到缺楼的页（18/19 条）整页跳过，删楼永远标不出来
     * - 新版按 lou 比对，lou 是帖子内的原始楼层位置、删楼不会让它前移，所以少几条也能精确算出缺哪几层
     *
     * 只作用于当前账号、库里已有的行；不删行、不清正文，界面继续展示历史内容并加标注。
     * 同一 lou 只会属于本页（分页按 lou 区间切），所以 page 条件足够，不会误伤别的页。
     */
    @Query(
        "UPDATE cache_post SET remoteDeleted = 1 " +
                "WHERE uid = :uid AND tid = :tid AND page = :page AND lou NOT IN (:lous)"
    )
    fun markMissingDeletedByLouRaw(uid: String, tid: Int, page: Int, lous: List<Int>)

    /** [markMissingDeletedByLouRaw] 的空列表保护：空 lous 会拼出无效的 NOT IN 条件 */
    @Transaction
    fun markMissingDeletedByLou(uid: String, tid: Int, page: Int, lous: List<Int>) {
        if (lous.isEmpty()) {
            return
        }
        markMissingDeletedByLouRaw(uid, tid, page, lous)
    }

    /**
     * 记下这次核对到的帖子级版本信号。
     *
     * 这是「点开缓存帖只发 1 个请求就知道整帖有没有变」的落地：下次进来比对
     * remoteRows（有没有新楼）、remoteLastPost（有没有新回复）、remoteLastModify（整帖有没有被改过）。
     * 写入时机只有真正拿到服务端响应那次，浏览留存不带这些值，不会误更新。
     */
    @Query(
        "UPDATE cache_topic SET remoteRows = :rows, remoteLastModify = :lastModify, " +
                "remoteLastPost = :lastPost, pageCapacity = :capacity, lastCheckedAt = :checkedAt " +
                "WHERE uid = :uid AND tid = :tid"
    )
    fun updateRemoteHeader(
        uid: String,
        tid: Int,
        rows: Int,
        lastModify: Int,
        lastPost: Int,
        capacity: Int,
        checkedAt: Long
    )

    /**
     * 核对的响应里本来就带着发帖人 / 最后回复人 / 发帖时间，
     * 顺手把库里空着的补上——老数据从「我的缓存」进一次帖就能补齐，不用再走一遍正常浏览。
     * 只填空值，已有值一律不动。
     */
    @Query(
        "UPDATE cache_topic SET " +
                "author = CASE WHEN (author IS NULL OR author = '') THEN :author ELSE author END, " +
                "lastPoster = CASE WHEN (lastPoster IS NULL OR lastPoster = '') THEN :lastPoster ELSE lastPoster END, " +
                "postDate = CASE WHEN postDate = 0 THEN :postDate ELSE postDate END " +
                "WHERE uid = :uid AND tid = :tid"
    )
    fun fillTopicHeaderMeta(
        uid: String,
        tid: Int,
        author: String?,
        lastPoster: String?,
        postDate: Int
    )

    /**
     * 末页追加：已存在的 pid 一律跳过，不更新正文，只把新楼层写进去。
     * 用于「已缓存的末页又出现新回复」——旧内容保持冻结，只补增量。
     */
    @Transaction
    fun appendPagePosts(topic: CacheTopicEntity, page: CachePageEntity, posts: List<CachePostEntity>) {
        val uid = topic.uid
        val existingPids = loadPosts(uid, page.tid, page.page).map { it.pid }.toSet()
        val fresh = posts.filter { it.pid !in existingPids }
        upsertTopic(CacheEntityMerger.mergeTopic(loadTopic(uid, topic.tid), topic))
        upsertPages(listOf(CacheEntityMerger.mergePage(loadPage(uid, page.tid, page.page), page)))
        if (fresh.isNotEmpty()) {
            upsertPosts(fresh)
        }
    }

    /**
     * 缓存任务收尾时按已知的 __ROWS 与页容量回写这一页的 lou 区间。
     *
     * 为什么单独开这个方法：已经缓存满的页在补缓存时会被冻结、不会重新请求，
     * 它的 louStart/louEnd 就一直是迁移前的 0，事后想按区间核对删楼就没有依据。
     *
     * 不动 returnedCount：那一列是「上次请求这一页时服务端实际返回了几条」，
     * 只在真正请求过该页时才有意义，这里没请求就保持原值。
     */
    @Query(
        "UPDATE cache_page SET totalRows = :totalRows, louStart = :start, louEnd = :end, " +
                "expectedCount = :expected, verifiedAt = :time " +
                "WHERE uid = :uid AND tid = :tid AND page = :page"
    )
    fun updatePageRange(
        uid: String,
        tid: Int,
        page: Int,
        totalRows: Int,
        start: Int,
        end: Int,
        expected: Int,
        time: Long
    )

    /** 缓存结束后按实际页数覆盖 pageCount（merge 规则是取较大值，这里需要真实值） */
    @Query("UPDATE cache_topic SET pageCount = :count WHERE uid = :uid AND tid = :tid")
    fun updatePageCount(uid: String, tid: Int, count: Int)

    /** 兼容旧数据：把历史上按「浏览留存」写入的行标成已缓存（新数据入库时已经是 1） */
    @Query("UPDATE cache_topic SET isCached = 1 WHERE uid = :uid AND tid = :tid")
    fun markCached(uid: String, tid: Int)

    /**
     * 只覆盖图片尺寸列，不动这一行的其它任何字段。
     *
     * 单独开一条 UPDATE 而不是整行 REPLACE：尺寸是渲染过程中陆续补齐的，
     * 整行写回会把同一时刻正在落库的正文/楼层状态用旧快照盖掉。
     * 这一楼还没入库时影响 0 行，属于正常情况（等下次落库、下次加载完成再补）。
     */
    @Query("UPDATE cache_post SET imageSizesJson = :json WHERE uid = :uid AND tid = :tid AND pid = :pid")
    fun updateImageSizes(uid: String, tid: Int, pid: Int, json: String?): Int

    /**
     * 阅读进度写库。只更新这几列，不动标题、正文索引等数据；
     * readRows 取较大值，保证服务端删楼时「上次读到的总楼数」不倒退。
     */
    @Query(
        "UPDATE cache_topic SET readPage = :page, readIndex = :index, readFloor = :floor, " +
                "readRows = MAX(readRows, :rows), readAt = :time, " +
                "subject = COALESCE(subject, :subject) WHERE uid = :uid AND tid = :tid"
    )
    fun updateReadProgress(
        uid: String,
        tid: Int,
        page: Int,
        index: Int,
        floor: Int,
        rows: Int,
        subject: String?,
        time: Long
    ): Int

    /** 进度先于帖子数据落库时的骨架行（不覆盖已存在的行） */
    @Query(
        "INSERT OR IGNORE INTO cache_topic " +
                "(uid, tid, subject, authorId, fid, replies, postDate, type, position, pageCount, updatedAt, " +
                "isCached, readPage, readIndex, readFloor, readRows, readAt) " +
                "VALUES (:uid, :tid, :subject, 0, 0, 0, 0, 0, 0, 0, :time, " +
                "0, :page, :index, :floor, :rows, :time)"
    )
    fun insertProgressRow(
        uid: String,
        tid: Int,
        subject: String?,
        page: Int,
        index: Int,
        floor: Int,
        rows: Int,
        time: Long
    )

    /** 保存阅读进度：行不存在时先补一行骨架，再更新 */
    @Transaction
    fun saveReadProgress(
        uid: String,
        tid: Int,
        page: Int,
        index: Int,
        floor: Int,
        rows: Int,
        subject: String?,
        time: Long = System.currentTimeMillis()
    ) {
        if (tid == 0 || page <= 0) {
            return
        }
        insertProgressRow(uid, tid, subject, page, index, floor, rows, time)
        updateReadProgress(uid, tid, page, index, floor, rows, subject, time)
    }

    /** 删除整个帖子的缓存（含浏览留存与阅读进度），只删当前账号那一份 */
    @Transaction
    fun removeTopic(uid: String, tid: Int) {
        deletePostsByTopic(uid, tid)
        deletePagesByTopic(uid, tid)
        deleteTopic(uid, tid)
    }
}
