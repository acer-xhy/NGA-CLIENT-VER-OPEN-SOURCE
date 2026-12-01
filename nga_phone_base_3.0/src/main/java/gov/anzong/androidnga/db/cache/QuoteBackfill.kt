package gov.anzong.androidnga.db.cache

import com.client.androidnga.core.data.model.ThreadInfo
import com.client.androidnga.core.parse.ThreadInfoParse
import com.client.androidnga.core.quote.QuoteRestorer
import com.justwen.androidnga.base.network.retrofit.RetrofitHelper
import com.justwen.androidnga.base.network.retrofit.RetrofitService
import gov.anzong.androidnga.Utils
import gov.anzong.androidnga.account.AccountDataScope
import gov.anzong.androidnga.service.HtmlConfigService
import io.reactivex.Observable
import io.reactivex.android.schedulers.AndroidSchedulers
import io.reactivex.schedulers.Schedulers

/**
 * 引用反查：把本页补不出来的被引用楼层找回来。
 *
 * 出的问题：一页只带本页 20 楼，跨页的「回复 / 引用」拿不到被引用楼正文，
 * 界面只能显示一行 `Reply to …`，既没引用框也没有被引用内容。
 *
 * 网页端看着能显示，是因为它的 contentQuoteCache 是会话内存：之前翻过被引用那一页，
 * 缓存里就留着那楼正文，回头才补得出；直接打开目标页或刷新就又变回一行 Reply to。
 * 客户端要的是持久结果，所以这里补到的内容会跟着整页一起落库。
 *
 * 补的顺序按「先本地、后网络」：
 * 1. 先翻本地缓存库：被引用楼以前缓存过（浏览过那一页、整帖缓存过）就直接拿来用，不耗流量；
 * 2. 缓存没有的才联网，而且**按页取**：引用头 `[pid=X,tid,P]` 的第三段就是被引用楼所在的页，
 *    请求这一页的整页数据（20 楼），落库走正常浏览那一套（[ArticleBrowseStore.persistFetchedPage]），
 *    所以补完引用框的同时这一页也成了缓存页。
 *    按 pid 单独请求（`read.php?pid=…`）只回一楼、楼号还被服务端归零，不能当整页用，只在前者失败时兜底补正文。
 *
 * 一轮最多补 [MAX_FETCH_PER_ROUND] 个 pid：一页里跨页引用最多也就几条，
 * 但极端帖子（大量「回复」）不能一次打十几个请求出去，剩下的等下次解析再补。
 * 失败与超时的 pid 记在 [tried] 里，避免同一楼每次滚动都重试。
 */
object QuoteBackfill {

    /** 一轮最多发几个按 pid 的请求 */
    private const val MAX_FETCH_PER_ROUND = 3

    /** 按 pid 请求的超时秒数：反查是给界面补内容，不能比正常进帖还慢 */
    private const val FETCH_TIMEOUT_SECONDS = 8L

    /** 已经请求过但没补上的 pid，避免反复重试；满了按最久未用淘汰 */
    private val tried = object : LinkedHashMap<Int, Boolean>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, Boolean>?): Boolean {
            return size > 2048
        }
    }

    /** 补到之后回调，参数是这次真正补上的 pid；一个都没补上就不会回调 */
    fun interface Callback {
        fun onFilled(pids: Set<Int>)
    }

    /**
     * @param tid    帖子 id
     * @param pids   这一页没补出来的被引用楼：pid → 它所在的页码（[ThreadInfo.unresolvedQuotes]）
     * @param callback 在主线程回调
     */
    @JvmStatic
    fun backfill(tid: Int, pids: Map<Int, Int>?, callback: Callback) {
        if (tid == 0 || pids.isNullOrEmpty()) {
            return
        }
        // 已经在池里的不用再查：可能别的页刚登记进来
        val targets = pids.filter { (pid, _) -> pid > 0 && !QuoteRestorer.contains(pid) }
        if (targets.isEmpty()) {
            return
        }
        Observable.fromCallable { resolve(tid, targets) }
            .subscribeOn(Schedulers.io())
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe({ filled ->
                if (filled.isNotEmpty()) {
                    callback.onFilled(filled)
                }
            }, {
                // 反查是增强项，失败不影响正文：保持原样（一行 Reply to）即可
            })
    }

    /** 后台线程执行，返回真正补上的 pid */
    private fun resolve(tid: Int, targets: Map<Int, Int>): Set<Int> {
        val filled = mutableSetOf<Int>()
        // 第一步：本地缓存。命中即用，不发请求
        runCatching {
            val uid = AccountDataScope.currentUid()
            val rows = CacheDatabase.getInstance().cacheDao()
                .loadPostsByPid(uid, tid, targets.keys.toList())
            for (row in rows) {
                QuoteRestorer.remember(row.pid, row.lou, row.rawContent ?: row.formatHtml)
                if (QuoteRestorer.contains(row.pid)) {
                    filled.add(row.pid)
                }
            }
        }
        // 第二步：缓存没有的，按引用头里那一页把整页取回来
        var fetched = 0
        for ((pid, page) in targets) {
            if (pid in filled) {
                continue
            }
            if (fetched >= MAX_FETCH_PER_ROUND) {
                break
            }
            if (!markTried(pid)) {
                continue
            }
            fetched++
            if (page > 0 && fetchPage(tid, page, pid)) {
                filled.add(pid)
                continue
            }
            // 页码缺失、或那一页里已经没有这个 pid（楼层被删改），退一步只补正文
            if (fetchPost(tid, pid)) {
                filled.add(pid)
            }
        }
        return filled
    }

    /**
     * 按页码取回整页：引用头 `[pid=X,tid,P]` 的第三段 P 就是被引用楼发帖时所在的页，
     * 整帖按 lou 分页、删楼不移动，所以这个页码现在依然指向那一页。
     *
     * 只认整页返回。`read.php?tid=…&pid=…` 那种只给单楼的形态不能用来落库：
     * 服务端把单楼返回的 lou 归零，既算不出它在哪一页，拿去写库还会把一楼塞进错的页，
     * 并让那一页其余楼层被判成「云端已删除」。
     */
    private fun fetchPage(tid: Int, page: Int, pid: Int): Boolean {
        val body = request("read.php?tid=" + tid + "&page=" + page + "&__output=8&noprefix&v2")
            ?: return false
        val data: ThreadInfo = ThreadInfoParse.parse(body, HtmlConfigService()) ?: return false
        val posts = data.postInfoList
        if (posts.isEmpty()) {
            return false
        }
        // 这一页里没有目标楼，说明页码对不上，按整页落库反而会覆盖掉对的缓存
        if (posts.none { it.pid == pid }) {
            return false
        }
        for (post in posts) {
            QuoteRestorer.remember(post.pid, post.lou, post.rawContent)
        }
        runCatching {
            ArticleBrowseStore.persistFetchedPage(tid, page, data)
        }
        return QuoteRestorer.contains(pid)
    }

    /**
     * 退化路径：只取这一楼，把正文补上。
     * 单楼返回不带真实楼号，引用块能展开但显示不出「第几楼」，所以不落库。
     */
    private fun fetchPost(tid: Int, pid: Int): Boolean {
        val body = request("read.php?tid=" + tid + "&pid=" + pid + "&__output=8&noprefix&v2")
            ?: return false
        val data: ThreadInfo = ThreadInfoParse.parse(body, HtmlConfigService()) ?: return false
        val post = data.postInfoList.firstOrNull { it.pid == pid } ?: return false
        QuoteRestorer.remember(post.pid, post.lou, post.rawContent)
        return QuoteRestorer.contains(pid)
    }

    private fun request(query: String): String? = runCatching {
        // getNGAHost() 自带结尾的斜杠，这里不要再补
        val url = Utils.getNGAHost() + query
        RetrofitHelper.getInstance()
            .service
            .get(url, emptyMap<String, String>())
            .timeout(FETCH_TIMEOUT_SECONDS, java.util.concurrent.TimeUnit.SECONDS)
            .blockingFirst()
    }.getOrNull()

    private fun markTried(pid: Int): Boolean = synchronized(tried) {
        if (tried.containsKey(pid)) {
            false
        } else {
            tried[pid] = true
            true
        }
    }

    /** 单测与排障用：清空「已尝试」记录 */
    fun clearTriedForTest() {
        synchronized(tried) { tried.clear() }
    }
}
