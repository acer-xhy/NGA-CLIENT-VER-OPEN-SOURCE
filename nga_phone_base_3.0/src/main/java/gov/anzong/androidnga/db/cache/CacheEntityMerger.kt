package gov.anzong.androidnga.db.cache

import com.alibaba.fastjson2.JSON
import com.client.androidnga.core.data.model.ImageDimension

/**
 * 「只增不减」合并规则。
 *
 * 同一帖、同一页可能被缓存多次（用户重新缓存本页）。如果第二次拿到的数据比第一次残缺
 * （服务端截断、删楼、解析字段缺失），直接 REPLACE 会把历史内容覆盖掉。
 * 这里按「新值优先、空值回退旧值、计数取较大、URL 列表取并集」合并，
 * 保证缓存只会越来越完整，唯一会真正删除的路径是用户手动删除整个缓存帖。
 */
object CacheEntityMerger {

    fun mergeTopic(old: CacheTopicEntity?, new: CacheTopicEntity): CacheTopicEntity {
        if (old == null || old.uid != new.uid) {
            return new
        }
        return new.copy(
            subject = new.subject.ifBlank(old.subject),
            author = new.author.ifBlank(old.author),
            authorId = new.authorId.ifZero(old.authorId),
            fid = new.fid.ifZero(old.fid),
            replies = maxOf(old.replies, new.replies),
            lastPoster = new.lastPoster.ifBlank(old.lastPoster),
            postDate = new.postDate.ifZero(old.postDate),
            board = new.board.ifBlank(old.board),
            titleFont = new.titleFont.ifBlank(old.titleFont),
            topicMisc = new.topicMisc.ifBlank(old.topicMisc),
            position = new.position.ifZero(old.position),
            pageCount = maxOf(old.pageCount, new.pageCount),
            // 一旦按已缓存入库就不再退回「未缓存」状态
            isCached = old.isCached || new.isCached,
            // 浏览写入的进度字段都是 0，用旧值兜住；真实进度由 saveReadProgress 走 UPDATE 写
            readPage = new.readPage.ifZero(old.readPage),
            readIndex = new.readIndex.ifZero(old.readIndex),
            readFloor = new.readFloor.ifZero(old.readFloor),
            readRows = maxOf(old.readRows, new.readRows),
            readAt = maxOf(old.readAt, new.readAt),
            // 浏览写入不带这些对账字段（都是 0），用旧值兜住，别把上次核对的基线冲掉
            remoteRows = new.remoteRows.ifZero(old.remoteRows),
            remoteLastModify = new.remoteLastModify.ifZero(old.remoteLastModify),
            remoteLastPost = new.remoteLastPost.ifZero(old.remoteLastPost),
            pageCapacity = new.pageCapacity.ifZero(old.pageCapacity),
            lastCheckedAt = maxOf(old.lastCheckedAt, new.lastCheckedAt)
        )
    }

    fun mergePage(old: CachePageEntity?, new: CachePageEntity): CachePageEntity {
        if (old == null || old.uid != new.uid) {
            return new
        }
        return new.copy(
            // 服务端删楼会让 totalRows 变小，保留较大的值，避免分页信息倒退
            totalRows = maxOf(old.totalRows, new.totalRows),
            attachHost = new.attachHost.ifBlank(old.attachHost),
            // lou 区间由页码和页容量决定，新值就是本次请求算出来的，直接用；
            // 只有 0（拿不到可信总位置数）时才退回旧区间
            louStart = new.louStart.ifZero(old.louStart),
            louEnd = new.louEnd.ifZero(old.louEnd),
            expectedCount = new.expectedCount.ifZero(old.expectedCount),
            returnedCount = new.returnedCount.ifZero(old.returnedCount),
            verifiedAt = maxOf(old.verifiedAt, new.verifiedAt)
        )
    }

    fun mergePost(old: CachePostEntity?, new: CachePostEntity): CachePostEntity {
        // tid 不同说明拿到的根本不是同一帖的同一楼（主楼 pid 恒为 0，最容易在这里串），
        // 不能把旧正文当成「这一楼的改动前内容」，直接按新行处理
        if (old == null || old.uid != new.uid || old.tid != new.tid) {
            return new
        }
        // 云端改过正文：只比服务端原文的归一化哈希。
        // 以前比 formatHtml，但它是按本地配置渲染出来的（夜间模式、图片开关、签名、域名、
        // 表情尺寸、本地黑名单都编进模板），同一楼换个设置就整篇「变了」，实测误报率超过 90%。
        val newHash = new.contentHash ?: ContentNormalizer.hash(new.rawContent)
        val oldHash = old.contentHash ?: ContentNormalizer.hash(old.rawContent)
        // 任一方拿不到原文时不判变更：字段缺失不等于这一楼被清空
        val contentChanged = newHash != null && oldHash != null && newHash != oldHash

        val mergedRaw = new.rawContent.ifBlank(old.rawContent)
        val previousRaw = if (contentChanged) old.rawContent else (new.previousRawContent ?: old.previousRawContent)
        val previousHtmlValue = if (contentChanged) old.formatHtml else (new.previousHtml ?: old.previousHtml)
        // 以前拿 formatHtml 当判据，写进过一批「跟当前正文其实一样」的快照：
        // 光是网页通道的 \n 和 App 通道的 <br/> 差一点，就足够让整页楼层都被标成「已修改」。
        // 这些快照不是真正的改动前内容，合并时顺手清掉，别让界面一直误标。
        val staleSnapshot = previousRaw != null &&
                ContentNormalizer.normalize(previousRaw) == ContentNormalizer.normalize(mergedRaw)

        return new.copy(
            fid = new.fid.ifZero(old.fid),
            author = new.author.ifBlank(old.author),
            authorId = new.authorId.ifZero(old.authorId),
            lou = new.lou.ifZero(old.lou),
            subject = new.subject.ifBlank(old.subject),
            vote = new.vote.ifBlank(old.vote),
            score = maxOf(old.score, new.score),
            postDate = new.postDate.ifBlank(old.postDate),
            signature = new.signature.ifBlank(old.signature),
            alterInfo = new.alterInfo.ifBlank(old.alterInfo),
            // 正文缺了就保留旧的，绝不用空串覆盖已缓存的内容
            formatHtml = new.formatHtml.ifBlank(old.formatHtml),
            rawContent = new.rawContent.ifBlank(old.rawContent),
            clientModel = new.clientModel.ifBlank(old.clientModel),
            muteTime = new.muteTime.ifBlank(old.muteTime),
            postCount = new.postCount.ifBlank(old.postCount),
            reputation = mergeReputation(old.reputation, new.reputation),
            memberGroup = new.memberGroup.ifBlank(old.memberGroup),
            avatarUrl = new.avatarUrl.ifBlank(old.avatarUrl),
            imageUrlListJson = mergeJsonArray(old.imageUrlListJson, new.imageUrlListJson),
            // 楼中楼整体返回，本次为空说明没解析到，保留旧的
            commentsJson = if (new.commentsJson.isNullOrBlank()) old.commentsJson else new.commentsJson,
            attachInfoJson = if (new.attachInfoJson.isNullOrBlank()) old.attachInfoJson else new.attachInfoJson,
            // 热点回复是服务端随 0 楼下发的，新结果没带就沿用旧的，别把老帖上已有的那块抹掉
            hotRepliesJson = if (new.hotRepliesJson.isNullOrBlank()) old.hotRepliesJson else new.hotRepliesJson,
            // 图片尺寸是「陆续量出来的」，两边各知道一部分：取并集，同一张图以新值为准。
            // 不能用「新的非空就整列替换」——新结果只带解析阶段算出的那几张时，
            // 会把上次加载完成才补上的外站图尺寸一起抹掉。
            imageSizesJson = mergeImageSizes(old.imageSizesJson, new.imageSizesJson),
            // 改动前的内容留档，界面在旁边标注「原数据」；没改动就沿用已有的快照。
            // previousRawContent 是新加的、按原文存，换主题也不影响看「以前写了什么」。
            previousHtml = if (staleSnapshot) null else previousHtmlValue,
            previousRawContent = if (staleSnapshot) null else previousRaw,
            contentHash = newHash ?: oldHash,
            verifiedAt = maxOf(old.verifiedAt, new.verifiedAt),
            // 这次请求里又出现了，说明云端没删，清掉删除标记
            remoteDeleted = false
        )
    }

    /**
     * 威望合并。
     *
     * `null` 是"这次没拿到"（匿名楼、资料缺失的占位用户），不是 0 威望，所以不能直接
     * 拿 0 参与取大——否则一次匿名楼的写入就会把已知的威望抹成 0。一边有一边没有时保留
     * 有值的那边；两边都有仍按原来的取大，避免先写入的旧小值覆盖新值。
     */
    private fun mergeReputation(old: Float?, new: Float?): Float? {
        if (old == null) {
            return new
        }
        if (new == null) {
            return old
        }
        return maxOf(old, new)
    }

    private fun mergeJsonArray(oldJson: String?, newJson: String?): String? {
        if (oldJson.isNullOrBlank()) {
            return newJson
        }
        if (newJson.isNullOrBlank()) {
            return oldJson
        }
        val merged = LinkedHashSet<Any?>()
        runCatching { JSON.parseArray(oldJson)?.let { merged.addAll(it) } }
        runCatching { JSON.parseArray(newJson)?.let { merged.addAll(it) } }
        return JSON.toJSONString(merged.toList())
    }

    /**
     * 图片尺寸表按 URL 取并集，同一张图以 [newJson] 为准。
     *
     * 两边的分工是：解析阶段只算得出文件名里带编码的图，外站图要等渲染时加载完成才补上。
     * 所以新一轮网络结果往往**缺**上次运行时补出来的那几条，整列替换会把它们丢掉，
     * 下次进帖又得重新等 Glide。
     *
     * 值是 `宽,高` 字符串，直接用 [CacheEntityMapper] 的解码做校验：坏掉的那条不参与合并。
     */
    private fun mergeImageSizes(oldJson: String?, newJson: String?): String? {
        if (oldJson.isNullOrBlank()) {
            return newJson
        }
        if (newJson.isNullOrBlank()) {
            return oldJson
        }
        val merged = LinkedHashMap<String, ImageDimension>()
        merged.putAll(CacheEntityMapper.decodeImageSizes(oldJson))
        merged.putAll(CacheEntityMapper.decodeImageSizes(newJson))
        return CacheEntityMapper.encodeImageSizes(merged)
    }

    private fun String?.ifBlank(fallback: String?): String? {
        return if (isNullOrBlank()) fallback else this
    }

    private fun Int.ifZero(fallback: Int): Int {
        return if (this == 0) fallback else this
    }
}
