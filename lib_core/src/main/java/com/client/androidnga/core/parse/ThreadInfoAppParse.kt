package com.client.androidnga.core.parse

import com.alibaba.fastjson2.JSON
import com.client.androidnga.core.data.bean.ThreadAppBean
import com.client.androidnga.core.data.html.AttachmentData
import com.client.androidnga.core.data.model.ThreadBasicInfo
import com.client.androidnga.core.data.model.ThreadInfo
import com.client.androidnga.core.data.model.ThreadPageInfo
import com.client.androidnga.core.data.model.ThreadPostInfo
import com.client.androidnga.core.image.NgaImageSize
import gov.anzong.androidnga.core.HtmlConvertFactory
import gov.anzong.androidnga.core.IHtmlConfigService

class ThreadInfoAppParse {

    companion object {
        @JvmStatic
        fun parse(rawData: String, config: IHtmlConfigService? = null): ThreadInfo? {
            return ThreadInfoAppParse().parseThreadInfo(rawData, config = config)
        }
    }

    private fun parseThreadInfo(
        jsStr: String,
        config: IHtmlConfigService?
    ): ThreadInfo? {
        val threadBean = JSON.parseObject(jsStr, ThreadAppBean::class.java) ?: return null
        val threadInfo = ThreadInfo().apply {
            rawData = jsStr
            basicInfo = parseBasicInfo(threadBean)
            totalRows = threadBean.vrows
            // app_api 没有 __R__ROWS 字段，本页条数就是 result.size；页容量由服务端给（perPage）
            returnedRows = threadBean.result.size
            pageCapacity = threadBean.perPage
            rowsTrusted = true
            pageInfo = parsePageInfo(threadBean)
            postInfoList = parsePostInfoList(threadBean, basicInfo, config)

        }
        return threadInfo
    }

    private fun parsePostInfoList(
        threadBean: ThreadAppBean,
        basicInfo: ThreadBasicInfo?,
        iHtmlConfigService: IHtmlConfigService?,
    ): List<ThreadPostInfo> {
        val postInfoList = mutableListOf<ThreadPostInfo>()
        for (i in 0 until threadBean.result.size) {
            val result = threadBean.result[i]
            val postInfo = ThreadPostInfo().apply {
                pid = result.pid
                tid = result.tid
                fid = result.fid
                lou = result.lou
                alterInfo = result.alterinfo
                vote = result.vote
                score = result.vote_good
                postDate = result.postdate
                rawContent = result.content.ifEmpty {
                    result.subject
                }
                subject = result.subject
                if (i == 0 && subject.isNullOrEmpty() && threadBean.currentPage == 1) {
                    subject = threadBean.tsubject
                }
                clientModel = ThreadParseUtils.parseClientModel(result.from_client)
                attachInfo = parseAttachInfo(result, basicInfo)
            }
            parseUserInfo(postInfo, result, iHtmlConfigService)
            postInfo.isThreadAuthor = postInfo.authorId == threadBean.tauthorid
            // 热点回复：与 JSON 直出通道保持同一口径，只认 0 楼带下来的那批。
            // 缺用户资料的单条跳过，不能因为它把整楼拖回 WebView。
            result.hotreply?.takeIf { it.isNotEmpty() }?.let { hot ->
                postInfo.hotReplies.addAll(parseHotReplies(hot, basicInfo, iHtmlConfigService))
            }
            if (iHtmlConfigService != null) {
                postInfo.formatHtml =
                    HtmlConvertFactory.convert(postInfo, basicInfo, iHtmlConfigService)
            }
            // 与 HTML 通道同一口径：尺寸在解析层定死，随楼层进内存、进缓存；
            // 热评渲染在 0 楼 sink 下，它的编码尺寸由 collectForPost 并进宿主楼层
            postInfo.imageSizes = NgaImageSize.collectForPost(postInfo)

            postInfoList.add(postInfo)
        }
        return postInfoList
    }

    fun parseUserInfo(
        postInfo: ThreadPostInfo,
        userBean: ThreadAppBean.Result,
        iHtmlConfigService: IHtmlConfigService?,
    ) {

        userBean.author?.let {
            postInfo.authorId = it.uid
            postInfo.postCount = it.postnum.toString()
            postInfo.isNuked = it.yz == -1
            postInfo.isMuted = it.buffs?.containsKey("105") ?: false
            postInfo.author = it.username
            postInfo.avatarUrl = it.avatar
            postInfo.isAnonymous = it.annoy?.startsWith("#anony_") == true
            postInfo.isBlocked =
                iHtmlConfigService?.isBlocked(postInfo.authorId.toString()) ?: false
            postInfo.signature = it.signature
            postInfo.memberGroup = it.member
            // 同上：缺 rvrc 保持 null，交给显示层显示「未知」
            postInfo.reputation = it.rvrc?.toFloatOrNull()?.div(10.0f)
        }
    }

    private fun parsePageInfo(threadBean: ThreadAppBean): ThreadPageInfo {
        val pageInfo = ThreadPageInfo().apply {
            authorid = threadBean.tauthorid
            subject = threadBean.tsubject
            author = threadBean.tauthor
            fid = threadBean.fid
            tid = threadBean.result[0].tid
        }
        return pageInfo
    }

    /**
     * app_api 的附件字段叫 `attches`（NGA 自己的拼写），是个数组，元素结构与
     * JSON 直出里的 `attachs` 相同，所以直接复用 [com.client.androidnga.core.data.bean.ThreadAttachBean]。
     *
     * 早先这里整块没解析，导致走兼容模式时楼层下方的「附件」区块整个不出现，
     * 而正文里的 `[img]` 又是指向附件的相对路径，两边同时失效，用户看到的就是「一张图都没有」。
     */
    private fun parseAttachInfo(
        result: ThreadAppBean.Result,
        basicInfo: ThreadBasicInfo?,
    ): List<AttachmentData> {
        val attachs = result.attches ?: return emptyList()
        val attachments = ArrayList<AttachmentData>(attachs.size)
        for (bean in attachs) {
            attachments.add(
                AttachmentData().apply {
                    attachUrl = bean.attachurl
                    thumb = bean.thumb
                    attachmentHost = basicInfo?.attachHost
                }
            )
        }
        return attachments
    }

    private fun parseBasicInfo(threadBean: ThreadAppBean): ThreadBasicInfo {
        val basicInfo = ThreadBasicInfo().apply {
            // attachPrefix 缺失时同样要兜底，否则附件 URL 会拼成 http://null/attachments/...
            attachHost = ThreadInfoParse.parseAttachHost(threadBean.attachPrefix)
        }
        return basicInfo
    }

    /**
     * 热点回复的兼容模式解析。
     *
     * 结构与普通楼层一致，逐条兜异常：某一条缺用户资料只丢这一条，
     * 不能让整楼因为一个「附加区块」降级回 WebView。
     */
    private fun parseHotReplies(
        hotMap: Map<String, ThreadAppBean.Result>,
        basicInfo: ThreadBasicInfo?,
        config: IHtmlConfigService?,
    ): List<ThreadPostInfo> {
        val rows = (0 until hotMap.size).mapNotNull { hotMap[it.toString()] }
        val result = mutableListOf<ThreadPostInfo>()
        rows.forEach { row ->
            val postInfo = runCatching {
                val info = ThreadPostInfo().apply {
                    pid = row.pid
                    tid = row.tid
                    fid = row.fid
                    lou = row.lou
                    alterInfo = row.alterinfo
                    vote = row.vote
                    score = row.vote_good
                    postDate = row.postdate
                    rawContent = row.content.ifEmpty { row.subject }
                    subject = row.subject
                    clientModel = ThreadParseUtils.parseClientModel(row.from_client)
                    attachInfo = parseAttachInfo(row, basicInfo)
                }
                parseUserInfo(info, row, config)
                info
            }.getOrNull() ?: return@forEach
            result.add(postInfo)
        }
        return result
    }
}

