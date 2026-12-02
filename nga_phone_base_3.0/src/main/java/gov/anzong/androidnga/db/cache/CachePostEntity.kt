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
 * 主键是 uid + tid + pid：同一楼层的正文按账号各存一份，删一个账号的缓存不会动到另一个账号。
 *
 * tid 必须进主键。服务端给的主楼 pid 恒为 0（见 `read.php?__output=8` 的 `"pid":0,"lou":0`），
 * 只按 uid + pid 做主键时全站所有帖子的主楼共用一行，后浏览的帖子会把上一帖的主楼整行顶掉，
 * 合并规则还会把被顶掉那份正文写进 previousHtml，界面上就出现「另一帖的正文」。
 */
@Entity(tableName = "cache_post", primaryKeys = ["uid", "tid", "pid"])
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
    /** 威望，null 表示这一楼没拿到（匿名楼、资料缺失），不是 0 威望 */
    val reputation: Float?,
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
    /**
     * 热点回复（ThreadPostInfo 列表的 JSON，只有 0 楼有）。
     *
     * 不落这一列的话，网络结果第一次能画出来，切页读缓存就整块消失——
     * 而这块内容是服务端随 0 楼一起下发的，不会单独再请求一次。
     */
    val hotRepliesJson: String? = null,
    /**
     * 这一楼正文图的像素尺寸表（JSON：`{"<原始URL>": "宽,高"}`）。
     *
     * 存它是为了让「再进帖子」时首帧就能按最终高度排版，不用等 Glide 把 intrinsic 尺寸回来。
     * 不存的话每次进帖都要重走一遍「先 0 高、加载完再撑开」，含图楼层在滚动中仍然会长高，
     * 锚点被拉回的现象照旧。
     *
     * 键是 `[img]` 里的原始地址（未补域名），解析阶段写的就是这一串，两边必须一致。
     * 值为空（null）表示这一楼还没有任何已知尺寸，**不是**「尺寸为 0」。
     */
    val imageSizesJson: String? = null,
    /** 云端改过这一楼时，改动前正文的 HTML 快照（最新正文仍在 formatHtml） */
    val previousHtml: String? = null,
    /** 改动前的原始 BBCode，仅供排查 */
    val previousRawContent: String? = null,
    /** 云端已删除：本地仍保留这一楼，只在界面上标注 */
    @ColumnInfo(defaultValue = "0")
    val remoteDeleted: Boolean = false,
    /**
     * 正文归一化后的 SHA-256（见 [ContentNormalizer]）。
     *
     * 判断「这一楼有没有被改过」只比这个值，不再比 formatHtml——后者带夜间模式、
     * 图片开关、签名、域名等本地配置，换个设置就整篇「变了」。
     */
    val contentHash: String? = null,
    /** 最近一次从云端确认这一楼的时间；0 表示还是首次写入、没核对过 */
    @ColumnInfo(defaultValue = "0")
    val verifiedAt: Long = 0
)
