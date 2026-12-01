package com.client.androidnga.core.data.model

import com.client.androidnga.core.data.html.AttachmentData
import gov.anzong.androidnga.common.base.JavaBean

class ThreadInfo : JavaBean {

    @JvmField
    var pageInfo: ThreadPageInfo? = null

    @JvmField
    var postInfoList: List<ThreadPostInfo> = emptyList()

    @JvmField
    var basicInfo: ThreadBasicInfo? = null

    /**
     * 帖子楼层位置总数（__ROWS）：最大 lou + 1。
     *
     * 注意这不是「现存楼层数」：删楼不会让它变小，只有新楼才会让它变大。
     * 分页按这个值切 lou 区间，所以它同时决定总页数和末页上界。
     */
    @JvmField
    var totalRows: Int = 0

    /**
     * 本次这一页服务端实际返回的楼层条数（__R__ROWS）。
     * 与 `postInfoList.size` 比对可以判断解析有没有丢行。
     */
    @JvmField
    var returnedRows: Int = 0

    /**
     * 服务端这一页的容量（__R__ROWS_PAGE，实测恒为 20）。
     * 不要再拿客户端常量 20 当页大小：账号设置可变，末页也不满。
     */
    @JvmField
    var pageCapacity: Int = 0

    /**
     * [totalRows] 是否可信。
     *
     * JSON 直出（__output=8）和 app_api 给的是服务端真实的楼层位置总数；
     * 网页解析只能靠 replies / 总页数估算，合集帖的 replies 与楼层数根本不同源
     * （实测 667 vs 194），那种估算值不能用来标「哪些楼被删了」。
     */
    @JvmField
    var rowsTrusted: Boolean = false

    /**
     * 从服务端获取的原始数据
     */
    var rawData: String? = null

    /**
     * 这次解析里没补全的「回复 / 引用」目标：被引用楼 pid → 它所在的页码。
     *
     * 附带的一页只含本页楼层，跨页引用取不到被引用楼正文时把 pid 记在这里，
     * 由上层决定怎么补：先翻本地缓存，缓存没有就按这一页请求回来（顺带落库），
     * 再拿这一页里该楼的正文与楼号补进引用块。
     *
     * 页码取自引用头 `[pid=X,tid,P]` 的第三段，是发帖时写进去的；整帖按 lou 分页、删楼不移动，
     * 所以之后帖子再涨楼也不会让这个页码失效。拿不到页码时记 0，退化到按 pid 只补正文。
     */
    @JvmField
    var unresolvedQuotes: MutableMap<Int, Int> = mutableMapOf()

}

class ThreadBasicInfo : JavaBean {

    @JvmField
    var attachHost: String? = null
}

class ThreadPostInfo : JavaBean {

    @JvmField
    var pid: Int = 0

    @JvmField
    var tid: Int = 0

    @JvmField
    var fid: Int = 0

    @JvmField
    var author: String? = null

    @JvmField
    var authorId: Int = 0

    @JvmField
    var lou: Int = 0

    @JvmField
    var subject: String? = null

    @JvmField
    var vote: String? = null

    @JvmField
    var score: Int = 0

    @JvmField
    var postDate: String? = null

    @JvmField
    var signature: String? = null

    @JvmField
    var alterInfo: String? = null

    @JvmField
    var formatHtml: String? = null

    @JvmField
    var rawContent: String? = null

    /**
     * 客户端类型
     */
    @JvmField
    var clientModel: ClientModel? = null

    /**
     * 是否被本地屏蔽
     */
    @JvmField
    var isBlocked = false

    /**
     * 是否匿名
     */
    @JvmField
    var isAnonymous = false

    /**
     * 是否被禁言
     */
    @JvmField
    var isMuted = false

    /**
     * 禁言时间
     */
    @JvmField
    var muteTime: String? = null

    /**
     * 账号是否被砍
     */
    @JvmField
    var isNuked = false

    /**
     * 是否是楼主
     */
    @JvmField
    var isThreadAuthor = false

    /**
     * 发帖数
     */
    @JvmField
    var postCount: String? = null

    /**
     * 威望。
     *
     * `null` 表示这一楼没拿到威望值，**不是** 0 威望：匿名楼与资料缺失的占位用户在 `__U` 里
     * 不带 `rvrc`，服务端本来就没给。此前用 0f 兜底，把"不知道"显示成了"0.0"。
     * 显示层按 null 显示「未知」；缓存里这一列因此必须可空，见 CacheDatabase 的 7→8 迁移。
     */
    @JvmField
    var reputation: Float? = null

    /**
     * 用户组
     */
    @JvmField
    var memberGroup: String? = null

    /**
     * 头像链接
     */
    @JvmField
    var avatarUrl: String? = null

    /**
     * 楼层图片链接列表
     */
    @JvmField
    var imageUrlList: MutableList<String> = ArrayList()

    /**
     * 是否是评论
     */
    @JvmField
    var isComment = false

    @JvmField
    var comments = mutableListOf<ThreadPostInfo>()

    /**
     * 附件信息
     */
    @JvmField
    var attachInfo: List<AttachmentData> = emptyList()

    /**
     * 本地缓存专用：这一楼在云端已经被删掉，界面上只做标注，本地数据不删
     */
    @JvmField
    var remoteDeleted = false

    /**
     * 本地缓存专用：这一楼被云端改过时，改动前正文的 HTML 快照
     */
    @JvmField
    var previousHtml: String? = null

    /**
     * 本地缓存专用：改动前正文的原始 BBCode。
     * previousHtml 是当时那份配置渲染出来的，换主题后样式对不上；要看「原文到底写了什么」用这个。
     */
    @JvmField
    var previousRawContent: String? = null

    /** 本地缓存专用：写入时算好的正文归一化哈希，比对用 */
    @JvmField
    var contentHash: String? = null

    /** 本地缓存专用：最近一次和云端核对这一楼的时间 */
    @JvmField
    var verifiedAt: Long = 0
}

enum class ClientModel(val modelName: String) {
    ANDROID("安卓客户端"),
    ANDROID_BROWSER("安卓浏览器"),
    IOS("苹果客户端"),
    IOS_BROWSER("苹果浏览器"),
    WP("Windows Phone客户端"),
    UNKNOWN("未知客户端"),
    UNKNOWN_BROWSER("未知浏览器")
}
