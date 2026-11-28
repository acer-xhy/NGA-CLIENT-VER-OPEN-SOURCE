package gov.anzong.androidnga.db.cache

import com.alibaba.fastjson2.JSON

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
            // 浏览写入不能把「主动缓存」标记冲掉
            isCached = old.isCached || new.isCached,
            // 浏览写入的进度字段都是 0，用旧值兜住；真实进度由 saveReadProgress 走 UPDATE 写
            readPage = new.readPage.ifZero(old.readPage),
            readIndex = new.readIndex.ifZero(old.readIndex),
            readFloor = new.readFloor.ifZero(old.readFloor),
            readRows = maxOf(old.readRows, new.readRows),
            readAt = maxOf(old.readAt, new.readAt)
        )
    }

    fun mergePage(old: CachePageEntity?, new: CachePageEntity): CachePageEntity {
        if (old == null || old.uid != new.uid) {
            return new
        }
        return new.copy(
            // 服务端删楼会让 totalRows 变小，保留较大的值，避免分页信息倒退
            totalRows = maxOf(old.totalRows, new.totalRows),
            attachHost = new.attachHost.ifBlank(old.attachHost)
        )
    }

    fun mergePost(old: CachePostEntity?, new: CachePostEntity): CachePostEntity {
        if (old == null || old.uid != new.uid) {
            return new
        }
        // 云端改过正文：把改动前的那份留到 previousHtml，新正文照常写入
        val htmlChanged = !new.formatHtml.isNullOrBlank() && !old.formatHtml.isNullOrBlank()
                && new.formatHtml != old.formatHtml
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
            reputation = maxOf(old.reputation, new.reputation),
            memberGroup = new.memberGroup.ifBlank(old.memberGroup),
            avatarUrl = new.avatarUrl.ifBlank(old.avatarUrl),
            imageUrlListJson = mergeJsonArray(old.imageUrlListJson, new.imageUrlListJson),
            // 楼中楼整体返回，本次为空说明没解析到，保留旧的
            commentsJson = if (new.commentsJson.isNullOrBlank()) old.commentsJson else new.commentsJson,
            attachInfoJson = if (new.attachInfoJson.isNullOrBlank()) old.attachInfoJson else new.attachInfoJson,
            // 改动前的内容留档，界面在旁边标注「原数据」；没改动就沿用已有的快照
            previousHtml = if (htmlChanged) old.formatHtml else (new.previousHtml ?: old.previousHtml),
            previousRawContent = if (htmlChanged) old.rawContent else (new.previousRawContent ?: old.previousRawContent),
            // 这次请求里又出现了，说明云端没删，清掉删除标记
            remoteDeleted = false
        )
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

    private fun String?.ifBlank(fallback: String?): String? {
        return if (isNullOrBlank()) fallback else this
    }

    private fun Int.ifZero(fallback: Int): Int {
        return if (this == 0) fallback else this
    }
}
