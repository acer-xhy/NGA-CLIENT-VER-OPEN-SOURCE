package gov.anzong.androidnga.db.cache

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 楼层合并规则的回归测试。
 *
 * 两条核心约定：
 * 1. 主楼 pid 恒为 0：合并时没有 tid 兜底会把上一帖主楼当成这一帖的历史数据
 * 2. 「有没有被改过」只比 rawContent 的归一化哈希：比 formatHtml 会因为本地配置差异整篇误报
 */
class CacheEntityMergerTest {

    private fun post(
        uid: String = "u1",
        tid: Int,
        pid: Int,
        html: String? = null,
        raw: String? = null,
        contentHash: String? = ContentNormalizer.hash(raw),
        previousHtml: String? = null,
        previousRaw: String? = null,
        remoteDeleted: Boolean = false,
        lou: Int = 0,
        reputation: Float? = 0f
    ) = CachePostEntity(
        uid = uid,
        pid = pid,
        tid = tid,
        page = 1,
        fid = 7,
        author = "author",
        authorId = 1,
        lou = lou,
        subject = "subject",
        vote = null,
        score = 0,
        postDate = "2026-11-26 23:42",
        signature = null,
        alterInfo = null,
        formatHtml = html,
        rawContent = raw,
        clientModel = null,
        isBlocked = false,
        isAnonymous = false,
        isMuted = false,
        muteTime = null,
        isNuked = false,
        isThreadAuthor = false,
        postCount = null,
        reputation = reputation,
        memberGroup = null,
        avatarUrl = null,
        imageUrlListJson = null,
        isComment = false,
        commentsJson = null,
        attachInfoJson = null,
        previousHtml = previousHtml,
        previousRawContent = previousRaw,
        remoteDeleted = remoteDeleted,
        contentHash = contentHash,
        verifiedAt = 0
    )

    @Test
    fun mergePostDifferentTopicSamePidDoesNotMerge() {
        // 两个帖子的主楼 pid 都是 0，正文当然不一样
        val old = post(tid = 100, pid = 0, raw = "A 帖主楼")
        val new = post(tid = 200, pid = 0, raw = "B 帖主楼")

        val merged = CacheEntityMerger.mergePost(old, new)

        assertEquals(200, merged.tid)
        assertEquals("B 帖主楼", merged.rawContent)
        // 关键：不能把 A 帖主楼当成「B 帖主楼的改动前内容」
        assertNull(merged.previousRawContent)
    }

    @Test
    fun mergePostRawChangedKeepsPreviousRaw() {
        val old = post(tid = 200, pid = 888, html = "旧渲染", raw = "旧正文")
        val new = post(tid = 200, pid = 888, html = "新渲染", raw = "新正文")

        val merged = CacheEntityMerger.mergePost(old, new)

        assertEquals("新正文", merged.rawContent)
        assertEquals("旧正文", merged.previousRawContent)
        assertEquals("旧渲染", merged.previousHtml)
    }

    @Test
    fun mergePostHtmlChangedButRawSameDoesNotMarkChange() {
        // 同一段原文，换了夜间模式/图片开关，渲染出来的 HTML 不一样：
        // 这不是正文变更，不能写「原数据」
        val old = post(tid = 200, pid = 888, html = "<p>浅色主题渲染</p>", raw = "同一段原文")
        val new = post(tid = 200, pid = 888, html = "<p>深色主题渲染</p>", raw = "同一段原文")

        val merged = CacheEntityMerger.mergePost(old, new)

        assertEquals("<p>深色主题渲染</p>", merged.formatHtml)
        assertNull(merged.previousHtml)
        assertNull(merged.previousRawContent)
    }

    @Test
    fun mergePostWhitespaceOnlyDiffDoesNotMarkChange() {
        val old = post(tid = 200, pid = 888, raw = "第一行\n第二行")
        val new = post(tid = 200, pid = 888, raw = "第一行  \r\n第二行   ")

        val merged = CacheEntityMerger.mergePost(old, new)

        assertNull(merged.previousRawContent)
    }

    @Test
    fun mergePostSameContentKeepsExistingSnapshot() {
        val old = post(tid = 200, pid = 888, raw = "正文", previousHtml = "更早的渲染", previousRaw = "更早的正文")
        val new = post(tid = 200, pid = 888, raw = "正文")

        val merged = CacheEntityMerger.mergePost(old, new)

        assertEquals("正文", merged.rawContent)
        assertEquals("更早的渲染", merged.previousHtml)
        assertEquals("更早的正文", merged.previousRawContent)
    }

    @Test
    fun mergePostBlankNewContentKeepsOldHtml() {
        val old = post(tid = 200, pid = 888, html = "正文", raw = "正文")
        val new = post(tid = 200, pid = 888, html = "", raw = "")

        val merged = CacheEntityMerger.mergePost(old, new)

        assertEquals("正文", merged.formatHtml)
        assertEquals("正文", merged.rawContent)
        // 拿不到原文时不判变更，避免把字段缺失当成「这一楼被清空」
        assertNull(merged.previousRawContent)
    }

    @Test
    fun mergePostReappearingClearsDeletedFlag() {
        val old = post(tid = 200, pid = 888, raw = "正文", remoteDeleted = true)
        val new = post(tid = 200, pid = 888, raw = "正文")

        val merged = CacheEntityMerger.mergePost(old, new)

        assertEquals(false, merged.remoteDeleted)
    }

    @Test
    fun mergePostAnotherAccountIsNotMerged() {
        val old = post(uid = "u1", tid = 200, pid = 888, raw = "账号 1 的正文")
        val new = post(uid = "u2", tid = 200, pid = 888, raw = "账号 2 的正文")

        val merged = CacheEntityMerger.mergePost(old, new)

        assertEquals("u2", merged.uid)
        assertEquals("账号 2 的正文", merged.rawContent)
        assertNull(merged.previousRawContent)
    }

    @Test
    fun mergePostStaleSnapshotIsCleared() {
        // 真机上的实况：旧库存的是 \n 版原文，App 通道回来的是 <br/> 版，
        // 早先那套判据把两边的差异当成了「正文被改」，于是往 previousRawContent 里
        // 写了一份跟当前正文完全一样的东西 —— 界面据此标了「云端已修改」。
        val old = post(
            tid = 200, pid = 888,
            raw = "第一行<br/>第二行",
            previousRaw = "第一行\n第二行",
            previousHtml = "<p>第一行<br/>第二行</p>"
        )
        val new = post(tid = 200, pid = 888, raw = "第一行\n第二行")

        val merged = CacheEntityMerger.mergePost(old, new)

        // 归一化后两边一样，不算改动，那份「改动前」的快照也留不住
        assertNull(merged.previousRawContent)
        assertNull(merged.previousHtml)
        assertEquals("第一行\n第二行", merged.rawContent)
    }

    @Test
    fun mergePostRealChangeIsNotCleared() {
        // 反向确认：真的改了一个字，快照必须留着，别被上面的清理误伤
        val old = post(tid = 200, pid = 888, raw = "第一行\n第二行", previousRaw = "第一行\n第二行")
        val new = post(tid = 200, pid = 888, raw = "第一行\n第二行改过了")

        val merged = CacheEntityMerger.mergePost(old, new)

        assertEquals("第一行\n第二行", merged.previousRawContent)
    }

    @Test
    fun mergePostAnonymousWriteDoesNotWipeKnownReputation() {
        // 匿名楼在 __U 里不带 rvrc，解析出 null。若把它当 0 参与取大，
        // 一次匿名楼的写入就会把这一楼已知的威望抹成 0。
        val old = post(tid = 200, pid = 888, raw = "正文", reputation = 1.2f)
        val new = post(tid = 200, pid = 888, raw = "正文", reputation = null)

        val merged = CacheEntityMerger.mergePost(old, new)

        assertEquals(1.2f, merged.reputation)
    }

    @Test
    fun mergePostReputationFilledWhenPreviouslyUnknown() {
        val old = post(tid = 200, pid = 888, raw = "正文", reputation = null)
        val new = post(tid = 200, pid = 888, raw = "正文", reputation = 0f)

        val merged = CacheEntityMerger.mergePost(old, new)

        // 0 是合法威望（新号），要能盖掉「未知」
        assertEquals(0f, merged.reputation)
    }

    @Test
    fun mergePostReputationTakesLargerWhenBothKnown() {
        val old = post(tid = 200, pid = 888, raw = "正文", reputation = 1.2f)
        val new = post(tid = 200, pid = 888, raw = "正文", reputation = 0.8f)

        val merged = CacheEntityMerger.mergePost(old, new)

        assertEquals(1.2f, merged.reputation)
    }

    @Test
    fun mergePostReputationStaysNullWhenBothUnknown() {
        val old = post(tid = 200, pid = 888, raw = "正文", reputation = null)
        val new = post(tid = 200, pid = 888, raw = "正文", reputation = null)

        val merged = CacheEntityMerger.mergePost(old, new)

        assertNull(merged.reputation)
    }

    @Test
    fun mergeTopicKeepsCachedFlagAndCounters() {
        val old = CacheTopicEntity(
            uid = "u1",
            tid = 200,
            subject = "标题",
            author = "作者",
            authorId = 1,
            fid = 7,
            replies = 103,
            lastPoster = "最后回复",
            postDate = 1,
            board = null,
            titleFont = null,
            type = 0,
            topicMisc = null,
            position = 0,
            pageCount = 6,
            updatedAt = 1,
            isCached = true,
            readPage = 2,
            readIndex = 5,
            readFloor = 30,
            readRows = 104,
            readAt = 100,
            remoteRows = 306,
            remoteLastModify = 1795796241,
            remoteLastPost = 1795793458,
            pageCapacity = 20,
            lastCheckedAt = 500
        )
        val browsing = old.copy(
            isCached = false,
            replies = 100,
            pageCount = 1,
            readPage = 0,
            readIndex = 0,
            readFloor = 0,
            readRows = 0,
            readAt = 0,
            // 普通浏览写库不带对账字段
            remoteRows = 0,
            remoteLastModify = 0,
            remoteLastPost = 0,
            pageCapacity = 0,
            lastCheckedAt = 0
        )
        val new = CacheEntityMerger.mergeTopic(old, browsing)

        assertEquals(103, new.replies)
        assertEquals(6, new.pageCount)
        assertTrue(new.isCached)
        assertEquals(2, new.readPage)
        assertEquals(104, new.readRows)
        // 浏览写入不能把上次核对出来的基线冲掉
        assertEquals(306, new.remoteRows)
        assertEquals(1795796241, new.remoteLastModify)
        assertEquals(1795793458, new.remoteLastPost)
        assertEquals(20, new.pageCapacity)
        assertEquals(500, new.lastCheckedAt)
    }

    @Test
    fun mergePageKeepsLargerTotalRowsAndNewLouRange() {
        val old = CachePageEntity(
            uid = "u1", tid = 200, page = 1, totalRows = 104, attachHost = "img.nga.cn",
            cachedAt = 1, louStart = 0, louEnd = 19, expectedCount = 20, returnedCount = 20, verifiedAt = 1
        )
        val new = old.copy(totalRows = 100, cachedAt = 2, returnedCount = 19, verifiedAt = 3)

        val merged = CacheEntityMerger.mergePage(old, new)

        assertEquals(104, merged.totalRows)
        assertEquals(19, merged.returnedCount)
        assertEquals(3, merged.verifiedAt)
    }
}
