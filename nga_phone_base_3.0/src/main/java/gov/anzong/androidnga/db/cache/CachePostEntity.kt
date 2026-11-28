package gov.anzong.androidnga.db.cache

import androidx.room.ColumnInfo
import androidx.room.Entity

/**
 * 楼层，对应界面渲染用的 [com.client.androidnga.core.data.model.ThreadPostInfo]。
 *
 * 图片一律只存 URL：正文 [formatHtml] 里的 `<img src>` 本身就是地址，
 * 头像 [avatarUrl]、楼层图 [imageUrlListJson]、附件 [attachInfoJson] 也全是地址字符串，
 * 不落任何图片二进制，缓存体积只跟文字量有关。
 *
 * 主键是 uid + pid：同一楼层的正文按账号各存一份，删一个账号的缓存不会动到另一个账号。
 */
@Entity(tableName = "cache_post", primaryKeys = ["uid", "pid"])
data class CachePostEntity(
    /** 数据归属账号 */
    val uid: String,
    val pid: Int,
    val tid: Int,
    val page: Int,
    val fid: Int,
    val author: String?,
    val authorId: Int,
    val lou: Int,
    val subject: String?,
    val vote: String?,
    val score: Int,
    val postDate: String?,
    val signature: String?,
    val alterInfo: String?,
    /** 正文 HTML，图片为 `<img src="URL">` */
    val formatHtml: String?,
    val rawContent: String?,
    val clientModel: String?,
    val isBlocked: Boolean,
    val isAnonymous: Boolean,
    val isMuted: Boolean,
    val muteTime: String?,
    val isNuked: Boolean,
    val isThreadAuthor: Boolean,
    val postCount: String?,
    val reputation: Float,
    val memberGroup: String?,
    /** 头像 URL，不存图片 */
    val avatarUrl: String?,
    /** 楼层图片 URL 列表（JSON 数组） */
    val imageUrlListJson: String?,
    val isComment: Boolean,
    /** 楼中楼评论（ThreadPostInfo 列表的 JSON） */
    val commentsJson: String?,
    /** 附件信息（AttachmentData 列表的 JSON，只有 URL 与域名） */
    val attachInfoJson: String?,
    /** 云端改过这一楼时，改动前正文的 HTML 快照（最新正文仍在 formatHtml） */
    val previousHtml: String? = null,
    /** 改动前的原始 BBCode，仅供排查 */
    val previousRawContent: String? = null,
    /** 云端已删除：本地仍保留这一楼，只在界面上标注 */
    @ColumnInfo(defaultValue = "0")
    val remoteDeleted: Boolean = false
)
