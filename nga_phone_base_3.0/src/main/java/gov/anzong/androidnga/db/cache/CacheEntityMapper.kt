package gov.anzong.androidnga.db.cache

import com.alibaba.fastjson2.JSON
import com.alibaba.fastjson2.TypeReference
import com.client.androidnga.core.data.html.AttachmentData
import com.client.androidnga.core.data.model.ClientModel
import com.client.androidnga.core.data.model.ImageDimension
import com.client.androidnga.core.data.model.ThreadBasicInfo
import com.client.androidnga.core.data.model.ThreadInfo
import com.client.androidnga.core.data.model.ThreadPageInfo
import com.client.androidnga.core.data.model.ThreadPostInfo
import gov.anzong.androidnga.account.AccountDataScope

/**
 * 界面对象（ThreadPageInfo / ThreadInfo / ThreadPostInfo）与数据库实体之间的转换。
 *
 * 表结构就是为了还原这几个对象而设计的，所以这里是一一映射，不做裁剪：
 * 渲染一页缓存不需要再联网、也不需要再解析原始 JSON。
 */
object CacheEntityMapper {

    /**
     * @param pageCount 已知总页数；浏览入库时按 totalRows 估算，主动缓存时由缓存任务传入
     * @param isCached  是否按「已缓存」入库。浏览一页与主动缓存一页走同一套落库逻辑，都传 true；
     *                  只有「进度骨架行」这类没有真实页面数据的记录才留 false
     * @param remoteRows 服务端楼层位置总数（__ROWS），只在可信任的响应里传，估算值传 0
     * @param pageCapacity 服务端每页容量（__R__ROWS_PAGE），未知传 0
     */
    @JvmOverloads
    fun toTopicEntity(
        info: ThreadPageInfo,
        pageCount: Int,
        isCached: Boolean = false,
        uid: String = AccountDataScope.currentUid(),
        remoteRows: Int = 0,
        pageCapacity: Int = 0
    ): CacheTopicEntity {
        return CacheTopicEntity(
            uid = uid,
            tid = info.tid,
            subject = info.subject,
            author = info.author,
            authorId = info.authorId,
            fid = info.fid,
            replies = info.replies,
            lastPoster = info.lastPoster,
            postDate = info.postDate,
            board = info.board,
            titleFont = info.titleFont,
            type = info.type,
            topicMisc = info.topicMisc,
            position = info.position,
            pageCount = pageCount,
            updatedAt = System.currentTimeMillis(),
            isCached = isCached,
            remoteRows = remoteRows,
            remoteLastModify = info.lastModify,
            remoteLastPost = info.lastPost,
            pageCapacity = pageCapacity,
            lastCheckedAt = if (remoteRows > 0) System.currentTimeMillis() else 0
        )
    }

    /** 只有 tid 的骨架行，服务端连页信息都没给时兜底 */
    @JvmOverloads
    fun emptyTopic(
        tid: Int,
        pageCount: Int,
        isCached: Boolean,
        uid: String = AccountDataScope.currentUid()
    ): CacheTopicEntity {
        return CacheTopicEntity(
            uid = uid,
            tid = tid,
            subject = null,
            author = null,
            authorId = 0,
            fid = 0,
            replies = 0,
            lastPoster = null,
            postDate = 0,
            board = null,
            titleFont = null,
            type = 0,
            topicMisc = null,
            position = 0,
            pageCount = pageCount,
            updatedAt = System.currentTimeMillis(),
            isCached = isCached
        )
    }

    fun toPageInfo(entity: CacheTopicEntity): ThreadPageInfo {
        return ThreadPageInfo().apply {
            tid = entity.tid
            subject = entity.subject
            author = entity.author
            authorId = entity.authorId
            authorid = entity.authorId
            fid = entity.fid
            replies = entity.replies
            lastPoster = entity.lastPoster
            postDate = entity.postDate
            board = entity.board
            titleFont = entity.titleFont
            type = entity.type
            topicMisc = entity.topicMisc
            position = entity.position
        }
    }

    @JvmOverloads
    fun toPageEntity(
        tid: Int,
        page: Int,
        threadInfo: ThreadInfo,
        uid: String = AccountDataScope.currentUid()
    ): CachePageEntity {
        val capacity = if (threadInfo.pageCapacity > 0) threadInfo.pageCapacity else CacheLouRange.DEFAULT_CAPACITY
        val totalRows = threadInfo.totalRows
        return CachePageEntity(
            uid = uid,
            tid = tid,
            page = page,
            totalRows = totalRows,
            attachHost = threadInfo.basicInfo?.attachHost,
            cachedAt = System.currentTimeMillis(),
            louStart = CacheLouRange.start(page, capacity),
            louEnd = CacheLouRange.end(page, capacity, totalRows, threadInfo.rowsTrusted),
            expectedCount = CacheLouRange.expectedCount(page, capacity, totalRows, threadInfo.rowsTrusted),
            returnedCount = threadInfo.returnedRows,
            verifiedAt = System.currentTimeMillis()
        )
    }

    @JvmOverloads
    fun toPostEntities(
        tid: Int,
        page: Int,
        posts: List<ThreadPostInfo>,
        uid: String = AccountDataScope.currentUid()
    ): List<CachePostEntity> {
        return posts.map { post ->
            CachePostEntity(
                uid = uid,
                pid = post.pid,
                tid = if (post.tid != 0) post.tid else tid,
                page = page,
                fid = post.fid,
                author = post.author,
                authorId = post.authorId,
                lou = post.lou,
                subject = post.subject,
                vote = post.vote,
                score = post.score,
                postDate = post.postDate,
                signature = post.signature,
                alterInfo = post.alterInfo,
                formatHtml = post.formatHtml,
                rawContent = post.rawContent,
                clientModel = post.clientModel?.name,
                isBlocked = post.isBlocked,
                isAnonymous = post.isAnonymous,
                isMuted = post.isMuted,
                muteTime = post.muteTime,
                isNuked = post.isNuked,
                isThreadAuthor = post.isThreadAuthor,
                postCount = post.postCount,
                reputation = post.reputation,
                memberGroup = post.memberGroup,
                avatarUrl = post.avatarUrl,
                imageUrlListJson = if (post.imageUrlList.isEmpty()) null else JSON.toJSONString(post.imageUrlList),
                isComment = post.isComment,
                commentsJson = if (post.comments.isEmpty()) null else JSON.toJSONString(post.comments),
                attachInfoJson = if (post.attachInfo.isEmpty()) null else JSON.toJSONString(post.attachInfo),
                hotRepliesJson = if (post.hotReplies.isEmpty()) null else JSON.toJSONString(post.hotReplies),
                imageSizesJson = encodeImageSizes(post.imageSizes),
                // 比对基准：服务端原文的归一化哈希。渲染后的 HTML 带本地配置，不能当基准。
                contentHash = ContentNormalizer.hash(post.rawContent),
                verifiedAt = System.currentTimeMillis()
            )
        }
    }

    fun toPostInfo(entity: CachePostEntity): ThreadPostInfo {
        val comments = parseList(entity.commentsJson, ThreadPostInfo::class.java).orEmpty()
        val attachInfo = parseList(entity.attachInfoJson, AttachmentData::class.java).orEmpty()
        val hotReplies = parseList(entity.hotRepliesJson, ThreadPostInfo::class.java).orEmpty()
        val imageUrls = parseList(entity.imageUrlListJson, String::class.java).orEmpty()
        return ThreadPostInfo().apply {
            pid = entity.pid
            tid = entity.tid
            fid = entity.fid
            author = entity.author
            authorId = entity.authorId
            lou = entity.lou
            subject = entity.subject
            vote = entity.vote
            score = entity.score
            postDate = entity.postDate
            signature = entity.signature
            alterInfo = entity.alterInfo
            formatHtml = entity.formatHtml
            rawContent = entity.rawContent
            clientModel = entity.clientModel?.let { name ->
                runCatching { ClientModel.valueOf(name) }.getOrNull()
            }
            isBlocked = entity.isBlocked
            isAnonymous = entity.isAnonymous
            isMuted = entity.isMuted
            muteTime = entity.muteTime
            isNuked = entity.isNuked
            isThreadAuthor = entity.isThreadAuthor
            postCount = entity.postCount
            reputation = entity.reputation
            memberGroup = entity.memberGroup
            avatarUrl = entity.avatarUrl
            imageUrlList = imageUrls.toMutableList()
            isComment = entity.isComment
            this.comments = comments.toMutableList()
            this.attachInfo = attachInfo
            this.hotReplies = hotReplies.toMutableList()
            imageSizes = decodeImageSizes(entity.imageSizesJson)
            remoteDeleted = entity.remoteDeleted
            previousHtml = entity.previousHtml
            previousRawContent = entity.previousRawContent
            contentHash = entity.contentHash
            verifiedAt = entity.verifiedAt
        }
    }

    /**
     * 还原一页：帖子描述 + 页级元信息 + 楼层列表，正好是渲染所需的全部内容。
     * rawData 留空，因为界面渲染只读 formatHtml / rawContent，不再需要服务端原文。
     */
    fun toThreadInfo(
        topic: CacheTopicEntity?,
        page: CachePageEntity,
        posts: List<CachePostEntity>
    ): ThreadInfo {
        return ThreadInfo().apply {
            pageInfo = topic?.let { toPageInfo(it) }
            postInfoList = posts.map { toPostInfo(it) }
            basicInfo = ThreadBasicInfo().apply { attachHost = page.attachHost }
            totalRows = page.totalRows
            rawData = null
        }
    }

    private fun <T> parseList(json: String?, clazz: Class<T>): List<T>? {
        if (json.isNullOrBlank()) {
            return null
        }
        return runCatching { JSON.parseArray(json, clazz)?.toList() }.getOrNull()
    }

    /**
     * 尺寸表落库格式：`{"<原始URL>": "宽,高"}`。
     *
     * 不用对象数组是为了让键（URL）直接可读、顺序稳定，方便排查时肉眼比对；
     * 空表返回 null，让这一列保持「没存过」而不是「存了个空对象」。
     */
    internal fun encodeImageSizes(sizes: Map<String, ImageDimension>): String? {
        if (sizes.isEmpty()) return null
        val encoded = LinkedHashMap<String, String>(sizes.size)
        for ((url, dimension) in sizes) {
            if (url.isEmpty() || !dimension.isValid) continue
            encoded[url] = dimension.encode()
        }
        return if (encoded.isEmpty()) null else JSON.toJSONString(encoded)
    }

    /** [encodeImageSizes] 的反向：单个键值坏掉只丢那一条，不影响其余尺寸 */
    internal fun decodeImageSizes(json: String?): MutableMap<String, ImageDimension> {
        if (json.isNullOrBlank()) return mutableMapOf()
        val raw = runCatching {
            JSON.parseObject(json, object : TypeReference<Map<String, String>>() {})
        }.getOrNull() ?: return mutableMapOf()
        val result = LinkedHashMap<String, ImageDimension>(raw.size)
        for ((url, value) in raw) {
            if (url.isEmpty()) continue
            val dimension = ImageDimension.decode(value) ?: continue
            result[url] = dimension
        }
        return result
    }
}
