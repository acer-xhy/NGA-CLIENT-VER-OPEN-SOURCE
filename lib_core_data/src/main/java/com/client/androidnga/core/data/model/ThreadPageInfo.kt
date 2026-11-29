package com.client.androidnga.core.data.model

import gov.anzong.androidnga.common.base.JavaBean

class ThreadPageInfo : JavaBean {
    var tid: Int = 0

    var author: String? = null

    var fid: Int = 0

    var authorId: Int = 0

    @JvmField
    var authorid = 0

    var lastPoster: String? = null

    var replies: Int = 0

    /**
     * 帖子级别的「最后修改时间」（服务端 Unix 秒）。
     *
     * 同一帖的每一页返回的是同一个值，与楼层无关，用来判断「整帖有没有被改过」只用请求一页。
     * 它到底跟不跟楼内正文编辑同步，目前还在实测阶段（见缓存校验任务的日志）。
     */
    var lastModify: Int = 0

    /** 帖子级别的「最后回复时间」（服务端 Unix 秒），同一帖每页一致，用来判断有没有新回复 */
    var lastPost: Int = 0

    /**
     * 本次访问时帖子的楼层位置总数（来自 __T.this_visit_rows），实测等于 __ROWS。
     * 只作对照用，算页数以 [ThreadInfo.totalRows] 为准。
     */
    var thisVisitRows: Int = 0

    var subject: String? = null

    var titleFont: String? = null

    var type: Int = 0

    var topicMisc: String? = null

    var page: Int = 0

    var pid: Int = 0

    var position: Int = 0

    var isAnonymity: Boolean = false

    var postDate: Int = 0

    var replyInfo: ReplyInfo? = null

    private var mBoard: String? = null

    /**
     * 是否是版面镜像
     */
    var isMirrorBoard: Boolean = false
        private set

    var board: String?
        get() = mBoard
        set(parentBoard) {
            mBoard = parentBoard
            isMirrorBoard = "版面镜像" == parentBoard
        }

    class ReplyInfo : JavaBean {
        var pidStr: String? = null

        var content: String? = null

        var subject: String? = null

        var postDate: String? = null

        var authorId: String? = null

        var tidStr: String? = null
    }

    override fun equals(other: Any?): Boolean {
        return other is ThreadPageInfo
                && tid == other.tid && pid == other.pid
    }

    override fun toString(): String {
        return "tid = $tid  pid = $pid"
    }
}
