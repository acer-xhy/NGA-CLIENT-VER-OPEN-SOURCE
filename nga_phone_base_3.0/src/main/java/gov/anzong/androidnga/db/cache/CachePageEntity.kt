package gov.anzong.androidnga.db.cache

import androidx.room.Entity

/**
 * 一页帖子的元信息。
 *
 * 主键是 [tid] + [page]，就是「整帖第 page 页」，只服务正常浏览的整帖缓存。
 * 只看某人 / 只看楼主是独立页面、完全走网络，不读不写这张表。
 */
@Entity(tableName = "cache_page", primaryKeys = ["tid", "page"])
data class CachePageEntity(
    val tid: Int,
    val page: Int,
    val totalRows: Int,
    /** 附件域名前缀，还原附件 URL 时要用 */
    val attachHost: String?,
    val cachedAt: Long
)
