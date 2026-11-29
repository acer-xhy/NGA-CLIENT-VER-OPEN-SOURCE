package gov.anzong.androidnga.db.cache

import androidx.room.ColumnInfo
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
    val cachedAt: Long,
    /**
     * 这一页覆盖的 lou 区间（闭区间）。
     *
     * 分页是按 lou 切的：第 N 页 = [(N-1)*容量, min(N*容量-1, 总位置数-1)]。
     * 区间里缺哪个 lou，就是哪一层被服务端删了 / 屏蔽了。
     */
    @ColumnInfo(defaultValue = "0")
    val louStart: Int = 0,
    @ColumnInfo(defaultValue = "0")
    val louEnd: Int = 0,
    /** 按区间算出来这一页「应该有」几条 lou，用于和实际返回条数比对 */
    @ColumnInfo(defaultValue = "0")
    val expectedCount: Int = 0,
    /** 写入时服务端这一页实际返回了几条（__R__ROWS） */
    @ColumnInfo(defaultValue = "0")
    val returnedCount: Int = 0,
    /** 最近一次和云端逐楼核对的时间；0 表示没核对过 */
    @ColumnInfo(defaultValue = "0")
    val verifiedAt: Long = 0
)
