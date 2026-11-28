package gov.anzong.androidnga.db.cache

import androidx.room.Entity

/**
 * 一页帖子的元信息。
 *
 * 主键是 uid + [tid] + [page]，就是「某个账号缓存的整帖第 page 页」。
 * 只看某人 / 只看楼主是独立页面、完全走网络，不读不写这张表。
 */
@Entity(tableName = "cache_page", primaryKeys = ["uid", "tid", "page"])
data class CachePageEntity(
    /** 数据归属账号 */
    val uid: String,
    val tid: Int,
    val page: Int,
    val totalRows: Int,
    /** 附件域名前缀，还原附件 URL 时要用 */
    val attachHost: String?,
    val cachedAt: Long
)
