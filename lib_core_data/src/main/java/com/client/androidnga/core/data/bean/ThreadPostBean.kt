package com.client.androidnga.core.data.bean

import gov.anzong.androidnga.common.base.JavaBean

/**
 * 每一行的内容
 */
class ThreadPostBean : JavaBean {
    @JvmField
    var tid: Int = 0

    @JvmField
    var fid: Int = 0

    @JvmField
    var authorid: Int = 0

    @JvmField
    var subject: String? = null

    @JvmField
    var vote: String? = null

    @JvmField
    var postdate: String? = null

    @JvmField
    var pid: Int = 0

    @JvmField
    var alterinfo: String? = null // something like "edited by ..."

    @JvmField
    var content: String? = null

    @JvmField
    var lou: Int = 0

    @JvmField
    var attachs: Map<String, ThreadAttachBean>? = null

    @JvmField
    var level: String? = null

    @JvmField
    var comment: Map<String, ThreadPostBean> = emptyMap()

    /**
     * 楼主帖附带的热点回复。
     *
     * 服务端只挂在 0 楼：key 是 "0".."n"，值是完整的楼层对象（结构与本类相同，作者信息在 `__U` 里）。
     * 网页版把它渲染在 0 楼正文之后，是一组气泡引用，末尾带「[原帖]」跳转。
     * 早先这里整块没解析，原生渲染的 0 楼就比网页版少一段内容。
     */
    @JvmField
    var hotreply: Map<String, ThreadPostBean>? = null

    @JvmField
    var from_client: String? = null

    @JvmField
    var score: Int = 0

}
