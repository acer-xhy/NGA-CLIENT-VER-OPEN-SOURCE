package gov.anzong.androidnga.db.cache

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

/**
 * 浏览历史的读写入口。
 *
 * 所有按账号读写的查询都必须带 uid，账号之间互不可见；
 * 只有缓存管理里的整库清理（[clearAllHistory]）是设备级、不分账号。
 *
 * 写入口径：
 * - 正常浏览用 [upsertHistory]，同 tid 覆盖整行并把 visitedAt 刷新成最新，列表里自然前移；
 * - 老 SP 数据迁移用 [insertHistoryIfAbsent]，库里已有的记录一律不覆盖，
 *   避免迁移把用户刚产生的访问时间改旧。
 */
@Dao
interface TopicHistoryDao {

    /** 当前账号的全部历史，最近访问在前 */
    @Query("SELECT * FROM topic_history WHERE uid = :uid ORDER BY visitedAt DESC")
    fun loadHistory(uid: String): List<TopicHistoryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertHistory(entries: List<TopicHistoryEntity>)

    /** 老数据迁移专用：已存在的 uid + tid 跳过，不覆盖库里的新记录 */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insertHistoryIfAbsent(entries: List<TopicHistoryEntity>)

    @Query("DELETE FROM topic_history WHERE uid = :uid AND tid = :tid")
    fun deleteHistory(uid: String, tid: Int): Int

    /** 浏览历史页的「删除全部」：只清当前账号 */
    @Query("DELETE FROM topic_history WHERE uid = :uid")
    fun clearHistory(uid: String): Int

    /** 缓存管理里的整库清理：清掉这台设备上所有账号的历史 */
    @Query("DELETE FROM topic_history")
    fun clearAllHistory(): Int

    @Query("SELECT COUNT(*) FROM topic_history WHERE uid = :uid")
    fun countHistory(uid: String): Int
}
