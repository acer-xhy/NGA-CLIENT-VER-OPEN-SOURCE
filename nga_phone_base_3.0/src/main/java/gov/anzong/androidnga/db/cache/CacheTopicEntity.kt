package gov.anzong.androidnga.db.cache

import androidx.room.ColumnInfo
import androidx.room.Entity

/**
 * 「我的缓存」的帖子索引，字段对应界面缓存列表里展示的那一条 [com.client.androidnga.core.data.model.ThreadPageInfo]。
 * 只保存描述信息（标题、作者、回复数等），正文在 [CachePostEntity] 里。
 *
 * 主键变成 uid + tid：同一个帖子在不同账号下各自有「是否缓存」和阅读进度，
 * 账号之间互不影响。
 */
@Entity(tableName = "cache_topic", primaryKeys = ["uid", "tid"])
data class CacheTopicEntity(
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
    val position: Int,
    /** 已缓存的页数，避免进详情前再扫一遍 */
    val pageCount: Int,
    /** 最近一次缓存时间，缓存列表按它倒序 */
    val updatedAt: Long,
    /**
     * 是否用户主动缓存。
     * 帖子详情每次翻页也会把这一页写进来（浏览即入库），但只有这里为 true 才出现在「我的缓存」。
     */
    @ColumnInfo(defaultValue = "0")
    val isCached: Boolean = false,
    /** 上次停留的页码，1 起；0 表示还没有阅读进度 */
    @ColumnInfo(defaultValue = "0")
    val readPage: Int = 0,
    /** 页内第一个可见条目的位置 */
    @ColumnInfo(defaultValue = "0")
    val readIndex: Int = 0,
    /** 最后读到的楼层号，主楼为 0 */
    @ColumnInfo(defaultValue = "0")
    val readFloor: Int = 0,
    /** 上次阅读时帖子的总楼数（含主楼），只增不减，用来算未读回复 */
    @ColumnInfo(defaultValue = "0")
    val readRows: Int = 0,
    /** 阅读进度更新时间 */
    @ColumnInfo(defaultValue = "0")
    val readAt: Long = 0
)
