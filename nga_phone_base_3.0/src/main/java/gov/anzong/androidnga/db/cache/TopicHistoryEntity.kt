package gov.anzong.androidnga.db.cache

import androidx.room.Entity

/**
 * 浏览历史。字段对应界面上历史列表里展示、以及点开帖子时需要的那部分
 * [com.client.androidnga.core.data.model.ThreadPageInfo]。
 *
 * 几个约定：
 * - 主键是 uid + tid：历史跟着账号走，同一个帖子在不同账号下各有一条，
 *   切号后互不可见。读写都必须带 uid，不要复用 [CacheTopicEntity] 那套缓存判断。
 * - 不做条数上限：老实现是 SharedPreferences 里只留 40 条，这里改成不限条数，
 *   清理只由用户主动触发（浏览历史页的「删除全部」或缓存管理里的整库清理）。
 * - 与 [CacheTopicEntity] 是两张表：那边是「帖子的正文缓存」，清空正文不影响历史，
 *   清空历史也不会让已经缓存的帖子读不出来。
 * - visitedAt 只用于排序。老 SP 数据迁移过来时没有真实时间，统一压到一天前，
 *   保证它们排在新记录之后，且彼此之间的原顺序不变。
 */
@Entity(tableName = "topic_history", primaryKeys = ["uid", "tid"])
data class TopicHistoryEntity(
    /** 数据归属账号，读写时必须和当前活动账号一致 */
    val uid: String,
    val tid: Int,
    val subject: String?,
    val author: String?,
    val authorId: Int,
    val fid: Int,
    val replies: Int,
    val lastPoster: String?,
    val postDate: Int,
    val board: String?,
    val titleFont: String?,
    val type: Int,
    val topicMisc: String?,
    /** 最近一次打开时停在的页码，点历史回到这一页 */
    val page: Int,
    /** 最近一次访问时间，列表按它倒序 */
    val visitedAt: Long
)
