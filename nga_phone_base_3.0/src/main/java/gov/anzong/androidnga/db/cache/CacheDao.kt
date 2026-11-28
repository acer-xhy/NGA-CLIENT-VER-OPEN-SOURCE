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
     * 缓存列表：只取当前账号主动缓存的帖子（浏览过的帖子也会入库，但 isCached 为 false，不进列表）。
     * 最近缓存的排前面。
     */
    @Query("SELECT * FROM cache_topic WHERE uid = :uid AND isCached = 1 ORDER BY updatedAt DESC")
    fun loadTopics(uid: String): List<CacheTopicEntity>

    @Query("SELECT * FROM cache_topic WHERE uid = :uid AND tid = :tid")
    fun loadTopic(uid: String, tid: Int): CacheTopicEntity?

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

    /** 按 pid 批量取已有楼层，用于「只增不减」的字段合并 */
    @Query("SELECT * FROM cache_post WHERE uid = :uid AND pid IN (:pids)")
    fun loadPostsByPid(uid: String, pids: List<Int>): List<CachePostEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertTopic(topic: CacheTopicEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertPages(pages: List<CachePageEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertPosts(posts: List<CachePostEntity>)

    @Query("DELETE FROM cache_post WHERE uid = :uid AND tid = :tid")
    fun deletePostsByTopic(uid: String, tid: Int)

    /** 缓存管理里的「清理帖子缓存」：只删楼层正文，保留缓存列表、阅读进度和页信息。 */
    @Query("DELETE FROM cache_post")
    fun clearAllPosts(): Int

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
     *                    这一页是完整整页数据，库里原本就有、但这次整页里没返回的楼层，
     *                    才补上 remoteDeleted 标记；新写进去的楼层不会被标。
     *                    普通浏览传 true；批量缓存的首次完整写入传 false（冻结语义，不做差异判定）。
     *                    返回条数不满一页（截断/半页）时调用方应传 false，避免误标。
     */
    @Transaction
    fun savePage(
        topic: CacheTopicEntity,
        page: CachePageEntity,
        posts: List<CachePostEntity>,
        markDeleted: Boolean = true
    ) {
        val uid = topic.uid
        upsertTopic(CacheEntityMerger.mergeTopic(loadTopic(uid, topic.tid), topic))
        upsertPages(listOf(CacheEntityMerger.mergePage(loadPage(uid, page.tid, page.page), page)))
        if (posts.isNotEmpty()) {
            val oldPosts = loadPostsByPid(uid, posts.map { it.pid }).associateBy { it.pid }
            upsertPosts(posts.map { CacheEntityMerger.mergePost(oldPosts[it.pid], it) })
            if (markDeleted) {
                // 先 upsert 再比对：本次写入的 pid 已在列表里，NOT IN 只会命中「此前入库、本次缺席」的旧行
                markMissingDeleted(uid, page.tid, page.page, posts.map { it.pid })
            }
        }
    }

    /**
     * 把「已经入库、但这一次完整整页请求里没再出现」的楼层标成「云端已删除」。
     *
     * 只作用于当前账号、库里已有的行：新插入的楼层 pid 必在 :pids 里，不会被命中；
     * 不删行、不清正文，界面继续展示历史内容并加标注。
     */
    @Query(
        "UPDATE cache_post SET remoteDeleted = 1 " +
                "WHERE uid = :uid AND tid = :tid AND page = :page AND pid NOT IN (:pids)"
    )
    fun markMissingDeleted(uid: String, tid: Int, page: Int, pids: List<Int>)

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

    /** 缓存结束后按实际页数覆盖 pageCount（merge 规则是取较大值，这里需要真实值） */
    @Query("UPDATE cache_topic SET pageCount = :count WHERE uid = :uid AND tid = :tid")
    fun updatePageCount(uid: String, tid: Int, count: Int)

    /** 用户手动缓存某帖时，把浏览留存的行升级为「我的缓存」 */
    @Query("UPDATE cache_topic SET isCached = 1 WHERE uid = :uid AND tid = :tid")
    fun markCached(uid: String, tid: Int)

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
