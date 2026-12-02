package com.client.androidnga.core.parse

import com.alibaba.fastjson2.JSON
import com.alibaba.fastjson2.JSONObject
import com.client.androidnga.core.data.bean.ThreadBean
import com.client.androidnga.core.data.bean.ThreadPageBean
import com.client.androidnga.core.data.bean.ThreadPostBean
import com.client.androidnga.core.data.bean.ThreadUserBean
import com.client.androidnga.core.data.html.AttachmentData
import com.client.androidnga.core.data.model.ThreadBasicInfo
import com.client.androidnga.core.data.model.ThreadInfo
import com.client.androidnga.core.data.model.ThreadPageInfo
import com.client.androidnga.core.data.model.ThreadPostInfo
import com.client.androidnga.core.image.NgaImageHost
import com.client.androidnga.core.image.NgaImageSize
import com.client.androidnga.core.quote.QuoteRestorer
import gov.anzong.androidnga.core.HtmlConvertFactory
import gov.anzong.androidnga.core.IHtmlConfigService

class ThreadInfoParse() {

    companion object {
        /**
         * 附件域名兜底。
         *
         * `_ATTACH_BASE_VIEW` 在部分帖子（新版附件、不带附件基址的版面）里根本不返回，
         * 解析出来就是 null，拼出的 URL 会变成 `http://null/attachments/xxx`。
         * 兜底值必须跟网页版 `<head>` 里的 `__ATTACH_BASE_VIEW` 一致：`img.nga.cn`。
         */
        internal const val DEFAULT_ATTACH_HOST = NgaImageHost.ATTACH_HOST

        /**
         * 把 `_ATTACH_BASE_VIEW` / `attachPrefix` 归一成纯域名。
         * 形如 `img.nga.178.com/attachments`、`//img.nga.178.com/...`、
         * `https://img.nga.178.com/...` 都取第一段有效域名。
         */
        @JvmStatic
        fun parseAttachHost(raw: String?): String {
            if (raw.isNullOrBlank()) return DEFAULT_ATTACH_HOST
            val host = raw.split("/").firstOrNull {
                it.isNotBlank() && !it.equals("http:", true) && !it.equals("https:", true)
            }
            return host ?: DEFAULT_ATTACH_HOST
        }

        @JvmStatic
        fun parse(rawData: String, config: IHtmlConfigService?): ThreadInfo? {
            return ThreadInfoParse().parseThreadInfo(rawData, config = config)
        }

        /**
         * 反查补到被引用楼之后，就地重补这一页的引用块。
         *
         * 只改内存对象：rawContent 重新展开、formatHtml 跟着重算，不上报、不写库。
         * 从库里读回来的楼层必须再走这一步——库里存的是当时那一份，跨页引用可能还是没展开的形态，
         * 而且读库这条路根本不经过解析，不补一遍就既不会显示引用框、也不会产生待反查的 pid。
         *
         * 这一趟还没补出来的目标会写进 [ThreadInfo.unresolvedQuotes]（pid → 页码），交给上层去反查。
         *
         * @return 有楼层变化时返回 true，界面据此重绘；没变化就别白刷
         */
        @JvmStatic
        fun restoreQuotes(info: ThreadInfo?, config: IHtmlConfigService?): Boolean {
            if (info == null || config == null) return false
            var changed = false
            val unresolved = mutableMapOf<Int, Int>()
            for (post in info.postInfoList) {
                var postChanged = false
                for (comment in post.comments) {
                    val restored = QuoteRestorer.restore(comment.rawContent, unresolved)
                    if (restored != comment.rawContent) {
                        comment.rawContent = restored
                        postChanged = true
                    }
                }
                val restored = QuoteRestorer.restore(post.rawContent, unresolved)
                if (restored != post.rawContent) {
                    post.rawContent = restored
                    postChanged = true
                }
                if (postChanged) {
                    post.formatHtml = HtmlConvertFactory.convert(post, info.basicInfo, config)
                    changed = true
                }
            }
            // 已经补到的目标从待办里清掉，免得同一批被反复请求
            info.unresolvedQuotes.keys.retainAll(unresolved.keys)
            unresolved.forEach { (pid, page) ->
                val known = info.unresolvedQuotes[pid]
                if (known == null || known == 0) info.unresolvedQuotes[pid] = page
            }
            return changed
        }
    }

    var threadBean: ThreadBean? = null

    val userMap = mutableMapOf<String, ThreadUserBean>()

    var threadInfo: ThreadInfo? = null

    var parseConfig: IHtmlConfigService? = null

    fun parseThreadInfo(
        jsStr: String,
        bean: ThreadBean? = null,
        config: IHtmlConfigService? = null
    ): ThreadInfo? {
        threadBean = bean ?: parserThreadBean(jsStr)
        if (threadBean == null) {
            return null
        }
        parseConfig = config

        threadInfo = ThreadInfo().apply {
            rawData = jsStr
            basicInfo = parseBasicInfo(threadBean?.__GLOBAL)
            pageInfo = parsePageInfo(threadBean?.__T)
            totalRows = threadBean?.__ROWS ?: 0
            returnedRows = threadBean?.__R__ROWS ?: 0
            pageCapacity = threadBean?.__R__ROWS_PAGE ?: 0
            rowsTrusted = true
            // 这一页补不出来的引用目标（pid → 页码），解析完交给上层去反查（缓存 → 按页请求）
            val unresolved = mutableMapOf<Int, Int>()
            postInfoList =
                parsePostInfoList(
                    threadBean!!.__R,
                    basicInfo,
                    threadBean!!.__ROWS,
                    unresolved
                )
            unresolvedQuotes = unresolved
        }
        return threadInfo
    }

    private fun getUserBean(authorId: String): ThreadUserBean {
        var userBean = userMap[authorId]
        if (userBean == null) {
            userBean = JSON.parseObject(
                threadBean!!.__U[authorId],
                ThreadUserBean::class.java
            )
            userMap[authorId] = userBean
        }
        return userBean
    }

    private fun parsePostInfoList(
        postMap: Map<String, ThreadPostBean>,
        basicInfo: ThreadBasicInfo?,
        count: Int = 0,
        unresolved: MutableMap<Int, Int>? = null,
    ): List<ThreadPostInfo> {
        val postInfoList = mutableListOf<ThreadPostInfo>()
        // 先整层登记一遍：后面的「回复」引用要靠它按 pid 取回被引用楼正文
        for (i in 0..<count) {
            val row: ThreadPostBean = postMap[i.toString()] ?: continue
            QuoteRestorer.remember(
                row.pid,
                row.lou,
                if (row.content.isNullOrEmpty()) row.subject else row.content
            )
        }
        for (i in 0..<count) {
            val row: ThreadPostBean = postMap[i.toString()] ?: continue
            val authorId = row.authorid
            val userBean = getUserBean(authorId.toString())
            val postInfo = parseThreadPostInfo(row, userBean)
            // 把 [b]Reply to …[/b] 还原成带框的引用块，并补上楼号；
            // 只改内存里的这份，接口原始 JSON 不动，下次还能重算
            postInfo.rawContent = QuoteRestorer.restore(postInfo.rawContent, unresolved)
            if (row.comment.isNotEmpty()) {
                postInfo.comments.addAll(parseCommentInfo(row, basicInfo, unresolved))
            }
            // 热点回复只挂在 0 楼。它不是这一页的楼层，不能混进 postInfoList，
            // 否则分页、楼号、删除对账全都会把它当成真实楼层。
            row.hotreply?.takeIf { it.isNotEmpty() }?.let { hot ->
                postInfo.hotReplies.addAll(parseHotReplies(hot, basicInfo, unresolved))
            }
            postInfo.isBlocked = parseConfig?.isBlocked(authorId.toString()) ?: false
            // 图片尺寸在解析这一层就固定下来，跟着楼层一起进内存、进缓存库；
            // 算不出来的不写，留给渲染层加载完成后回写（见 NgaImageSize.collect）
            // 热点回复渲染在 0 楼的 sink 下，它的编码尺寸由 collectForPost 并进这一楼
            postInfo.imageSizes = NgaImageSize.collectForPost(postInfo)
            // 附件必须先于渲染赋值：HtmlConvertFactory 是拿 row.attachInfo 拼「附件」区块的，
            // 顺序反了就渲染出一份没有附件的 HTML，再写进缓存，之后每次读缓存都缺图。
            postInfo.attachInfo = parsePostAttachInfo(row, basicInfo)
            postInfo.formatHtml = HtmlConvertFactory.convert(
                postInfo,
                basicInfo,
                parseConfig
            )
            postInfo.isComment = isComment(postInfo, row)
            postInfoList.add(postInfo)
        }
        return postInfoList
    }

    /**
     * 附件要带上下发的附件主机，否则 URL 会拼成 `http://null/attachments/...`。
     *
     * [basicInfo] 必须由调用方传入，不能读 [threadInfo]：这个方法是在
     * `threadInfo = ThreadInfo().apply { ... }` 的 apply 块里被调用的，
     * 那时字段还没赋值，读到的一直是 null。
     */
    private fun parsePostAttachInfo(postBean: ThreadPostBean, basicInfo: ThreadBasicInfo?): List<AttachmentData> {
        if (postBean.attachs != null) {
            val attachments: MutableList<AttachmentData> = ArrayList()
            for (entry in postBean.attachs!!.entries) {
                val data = AttachmentData()
                data.attachUrl = entry.value.attachurl
                data.thumb = entry.value.thumb
                data.attachmentHost = basicInfo?.attachHost
                attachments.add(data)
            }
            return attachments
        } else {
            return emptyList()
        }
    }

    private fun isComment(row: ThreadPostInfo, bean: ThreadPostBean): Boolean {
        return row.alterInfo.isNullOrEmpty()
                && row.attachInfo.isEmpty()
                && row.comments.isEmpty()
                && row.fid == 0
                && bean.level == null
                && row.signature.isNullOrEmpty()
    }

    private fun parseCommentInfo(
        postBean: ThreadPostBean,
        basicInfo: ThreadBasicInfo?,
        unresolved: MutableMap<Int, Int>? = null,
    ): List<ThreadPostInfo> {
        val comments =
            parsePostInfoList(postBean.comment, basicInfo, postBean.comment.size, unresolved)
        return comments
    }

    /**
     * 解析 0 楼附带的热点回复。
     *
     * 结构跟普通楼层一样，作者信息同样在 `__U` 里，所以走同一套 [parseThreadPostInfo]。
     * 但这里是「锦上添花」的区块：某一条缺用户资料、或者引用还原失败，都只丢这一条，
     * 不能让整楼跟着回退或者崩掉，因此逐条兜住异常。
     */
    internal fun parseHotReplies(
        hotMap: Map<String, ThreadPostBean>,
        basicInfo: ThreadBasicInfo?,
        unresolved: MutableMap<Int, Int>?,
    ): List<ThreadPostInfo> {
        val rows = (0 until hotMap.size).mapNotNull { hotMap[it.toString()] }
        // 先整批登记正文，热点回复之间互相引用时才有东西可还原
        rows.forEach { row ->
            QuoteRestorer.remember(
                row.pid,
                row.lou,
                if (row.content.isNullOrEmpty()) row.subject else row.content
            )
        }
        val result = mutableListOf<ThreadPostInfo>()
        rows.forEach { row ->
            val postInfo = runCatching {
                parseThreadPostInfo(row, getUserBean(row.authorid.toString())).apply {
                    rawContent = QuoteRestorer.restore(rawContent, unresolved)
                    // 尺寸不在这里填：热评渲染在宿主楼层的 sink 下，由调用方把这份正文的
                    // 编码尺寸并进 0 楼的表（见 parsePostInfoList）
                    attachInfo = parsePostAttachInfo(row, basicInfo)
                    // 没有渲染配置就别生成 HTML：这块区域只给原生渲染用，
                    // 而且 HtmlConvertFactory 初始化要读 assets，纯 JVM 环境下会失败。
                    if (parseConfig != null) {
                        formatHtml = HtmlConvertFactory.convert(this, basicInfo, parseConfig)
                    }
                    isBlocked = parseConfig?.isBlocked(row.authorid.toString()) ?: false
                }
            }.getOrNull() ?: return@forEach
            result.add(postInfo)
        }
        return result
    }

    private fun parsePageInfo(pageBean: ThreadPageBean?): ThreadPageInfo? {
        if (pageBean == null) {
            return null
        }
        return ThreadPageInfo().apply {
            tid = pageBean.tid
            fid = pageBean.fid
            authorId = pageBean.authorid
            // 缓存列表要按发帖人/最后回复人/发帖时间显示，跟普通帖子列表同一套字段，__T 里都有
            author = pageBean.author
            lastPoster = pageBean.lastposter
            postDate = pageBean.postdate
            type = pageBean.type
            topicMisc = pageBean.topic_misc
            replies = pageBean.replies
            subject = pageBean.subject
            // 这三个是帖子级别的版本信号，同一帖任何一页返回都一样，用来判断「整帖有没有变过」
            lastModify = pageBean.lastmodify
            lastPost = pageBean.lastpost
            thisVisitRows = pageBean.this_visit_rows
        }
    }


    private fun parseBasicInfo(globalStr: String?): ThreadBasicInfo? {
        if (globalStr == null) {
            return null
        }
        val global = JSONObject.parseObject(globalStr)
        val basicInfo = ThreadBasicInfo()
        val data = global.getString("_ATTACH_BASE_VIEW")
        basicInfo.attachHost = parseAttachHost(data)
        return basicInfo
    }


    fun parserThreadBean(jsStr: String): ThreadBean? {
        var js = jsStr
        if (js.isEmpty()) {
            return null
        } else if (js.contains("/*error fill content")) {
            js = js.substringBefore("/*error fill content")
        }

        js = js.replace("/\\*\\\$js\\$\\*/".toRegex(), "")
            .replace("\"content\":\\+(\\d+),".toRegex(), "\"content\":\"+$1\",")
            .replace("\"subject\":\\+(\\d+),".toRegex(), "\"subject\":\"+$1\",")
            .replace("\"content\":(0\\d+),".toRegex(), "\"content\":\"$1\",")
            .replace("\"subject\":(0\\d+),".toRegex(), "\"subject\":\"$1\",")
            .replace("\"author\":(0\\d+),".toRegex(), "\"author\":\"$1\",")
            .replace("\"alterinfo\":\"\\[(\\w|\\s)+]\\s+\",".toRegex(), "") //部分页面打不开的问题

        val objStr = JSON.parseObject(js).getString("data")
        return JSON.parseObject(objStr, ThreadBean::class.java)
    }

    fun parseUserInfo(
        postInfo: ThreadPostInfo,
        userBean: ThreadUserBean,
    ) {
        val buffs = userBean.buffs
        val yz = userBean.yz
        val mutedTime = userBean.mute_time
        if ("-1" == yz) {
            postInfo.isNuked = true
        } else if (buffs.containsKey("117") || buffs.containsKey("105") || !mutedTime.isNullOrEmpty() && "0" != mutedTime) {
            postInfo.isMuted = true
        }

        val userName = userBean.username
        if (userName.length == 39 && userName.startsWith("#anony_")) {
            postInfo.isAnonymous = true
        }

        if (threadBean!!.__T?.authorid == userBean.uid) {
            postInfo.isThreadAuthor = true
        }
        postInfo.apply {
            avatarUrl = ForumParsekUtils.parseAvatarUrl(userBean.avatar)
            val groupObj = JSON.parseObject(threadBean!!.__U["__GROUPS"])
            memberGroup = groupObj.getJSONObject(userBean.memberid).getString("0")
            postCount = userBean.postnum;
            // 缺 rvrc 就是没拿到，保持 null，不要再兜成 0f：那会把"未知"显示成"0.0 威望"
            reputation = userBean.rvrc?.toFloatOrNull()?.div(10.0f)
            author = if (isAnonymous) {
                ThreadParseUtils.parseAnonymousName(userBean.username)
            } else {
                userBean.username
            }
            signature = userBean.signature
        }

    }


    fun parseThreadPostInfo(row: ThreadPostBean, userBean: ThreadUserBean): ThreadPostInfo {
        val postInfo = ThreadPostInfo().apply {
            tid = row.tid
            pid = row.pid
            fid = row.fid
            authorId = row.authorid
            clientModel = ThreadParseUtils.parseClientModel(row.from_client)
            lou = row.lou
            vote = row.vote
            postDate = row.postdate
            alterInfo = row.alterinfo
            if (row.content.isNullOrEmpty()) {
                rawContent = row.subject
            } else {
                rawContent = row.content
                subject = row.subject
            }
            score = row.score
        }
        parseUserInfo(postInfo, userBean)
        return postInfo
    }

}