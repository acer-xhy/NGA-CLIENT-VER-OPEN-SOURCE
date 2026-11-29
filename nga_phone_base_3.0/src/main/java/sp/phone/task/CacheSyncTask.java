package sp.phone.task;

import android.os.Handler;
import android.os.Looper;

import com.client.androidnga.core.data.model.ThreadInfo;
import com.client.androidnga.core.data.model.ThreadPageInfo;
import com.client.androidnga.core.data.model.ThreadPostInfo;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import gov.anzong.androidnga.account.AccountDataScope;
import gov.anzong.androidnga.db.cache.ArticleBrowseStore;
import gov.anzong.androidnga.db.cache.CacheDao;
import gov.anzong.androidnga.db.cache.CacheDatabase;
import gov.anzong.androidnga.db.cache.CachePostEntity;
import gov.anzong.androidnga.db.cache.CacheSyncLog;
import gov.anzong.androidnga.db.cache.CacheTopicEntity;
import gov.anzong.androidnga.db.cache.ContentNormalizer;
import gov.anzong.androidnga.http.OnHttpCallBack;
import sp.phone.mvp.model.ArticleListModel;
import sp.phone.mvp.model.convert.ErrorConvertFactory;
import sp.phone.param.ArticleListParam;

/**
 * 缓存帖的「有没有变」检查与逐页核对。
 *
 * 口径：
 * 1. 检查只发 1 个请求（第 1 页），拿帖子级信号：__ROWS（楼层位置总数）、
 *    __T.lastpost（最后回复）、__T.lastmodify（最后修改）、__R__ROWS_PAGE（页容量）。
 *    这三个都是同一帖任何一页返回都一样的值，所以不需要扫全帖。
 * 2. __ROWS 变大 = 有新楼层（它只增不减，删楼不会让它变小）。
 *    lastpost 变大 = 有新回复。lastmodify 变化 = 帖子的元信息/正文可能被改过。
 * 3. lastmodify 到底跟不跟「楼内正文编辑」同步还在实测阶段，所以它只作为「可能变了」的提示，
 *    真正的正文变更判定在逐页核对时按每楼 rawContent 的归一化哈希做。
 * 4. 检查阶段不改用户的缓存数据，只把这次的帖子级信号写回索引当基线。
 * 5. 逐页核对由用户确认后触发，串行请求、页间抖动，每页落库时按 lou 区间做删除比对、
 *    按哈希做正文变更比对，并把每页结果写进 cache_sync.jsonl 供事后分析。
 */
public class CacheSyncTask {

    public enum State {
        /** 本地还没建立基线（旧数据升级上来，或第一次检查），本次只记基线，不提示更新 */
        BASELINE,
        /** 三项信号都没变 */
        UNCHANGED,
        /** __ROWS 变大，有新楼层 */
        NEW_ROWS,
        /** lastpost 变大，有新回复 */
        NEW_REPLY,
        /** lastmodify 变了，帖子可能被改过 */
        MODIFIED,
        /** 帖子在服务端已经不存在 / 无权访问 */
        GONE,
        /** 网络失败，判断不了 */
        UNREACHABLE
    }

    public static class CheckResult {

        public final int tid;

        public final State state;

        /** 本地实际缓存到的楼层数（cache_post 行数），不是服务端楼层位置数 */
        public final int localRows;

        public final int remoteRows;

        public final int localLastModify;

        public final int remoteLastModify;

        public final int localLastPost;

        public final int remoteLastPost;

        public final int pageCapacity;

        /** 第 1 页里正文哈希变了的楼层数；第 1 页没缓存过时为 0 */
        public final int pageOneChanged;

        /** 第 1 页是否真的做了逐楼比对（本地没有第 1 页时为 false） */
        public final boolean pageOneChecked;

        public final String message;

        CheckResult(int tid, State state, int localRows, int remoteRows,
                    int localLastModify, int remoteLastModify,
                    int localLastPost, int remoteLastPost, int pageCapacity,
                    int pageOneChanged, boolean pageOneChecked, String message) {
            this.tid = tid;
            this.state = state;
            this.localRows = localRows;
            this.remoteRows = remoteRows;
            this.localLastModify = localLastModify;
            this.remoteLastModify = remoteLastModify;
            this.localLastPost = localLastPost;
            this.remoteLastPost = remoteLastPost;
            this.pageCapacity = pageCapacity;
            this.pageOneChanged = pageOneChanged;
            this.pageOneChecked = pageOneChecked;
            this.message = message;
        }
    }

    public static class VerifyResult {

        public final int tid;

        public final int verifiedPages;

        public final int failedPages;

        /** 本次核对里发现「云端已经没有了」的楼层数（含原本就标着的） */
        public final int missingFloors;

        /** 本次核对里发现正文变了的楼层数 */
        public final int changedFloors;

        /** 本次核对新增的楼层数 */
        public final int newFloors;

        public final String message;

        VerifyResult(int tid, int verifiedPages, int failedPages, int missingFloors,
                     int changedFloors, int newFloors, String message) {
            this.tid = tid;
            this.verifiedPages = verifiedPages;
            this.failedPages = failedPages;
            this.missingFloors = missingFloors;
            this.changedFloors = changedFloors;
            this.newFloors = newFloors;
            this.message = message;
        }
    }

    public interface Listener {

        void onCheckResult(CheckResult result);

        void onVerifyProgress(int page, int current, int total);

        void onVerifyFinished(VerifyResult result);
    }

    private static final long REQUEST_TIMEOUT_MS = 30_000L;

    private static final int PAGE_INTERVAL_MIN_MS = 400;

    private static final int PAGE_INTERVAL_MAX_MS = 600;

    private static final int DEFAULT_PAGE_SIZE = 20;

    private static volatile CacheSyncTask sRunning;

    private final int mTid;

    private final String mUid;

    private final boolean mVerifyMode;

    private final Handler mMainHandler = new Handler(Looper.getMainLooper());

    private volatile Listener mListener;

    private volatile boolean mCancelled;

    private CacheSyncTask(int tid, boolean verifyMode, Listener listener) {
        mTid = tid;
        mUid = AccountDataScope.INSTANCE.currentUid();
        mVerifyMode = verifyMode;
        mListener = listener;
    }

    /** 只检查有没有变化，发 1 个请求，不动缓存数据 */
    public static CacheSyncTask check(int tid, Listener listener) {
        return start(tid, false, listener);
    }

    /** 逐页核对：会重新请求每一页并写库，正文变更/删除标记在这一步产生 */
    public static CacheSyncTask verify(int tid, Listener listener) {
        return start(tid, true, listener);
    }

    private static CacheSyncTask start(int tid, boolean verifyMode, Listener listener) {
        CacheSyncTask task = new CacheSyncTask(tid, verifyMode, listener);
        sRunning = task;
        Thread thread = new Thread(task::runTask, "cache-sync-" + tid);
        thread.start();
        return task;
    }

    public static boolean isRunning() {
        return sRunning != null;
    }

    public void setListener(Listener listener) {
        mListener = listener;
    }

    public void cancel() {
        mCancelled = true;
    }

    private void runTask() {
        try {
            if (mVerifyMode) {
                doVerify();
            } else {
                doCheck();
            }
        } catch (Throwable t) {
            t.printStackTrace();
            if (mVerifyMode) {
                notifyVerifyFinished(new VerifyResult(mTid, 0, 0, 0, 0, 0,
                        "核对出错：" + ErrorConvertFactory.getErrorMessage(t)));
            } else {
                notifyCheckResult(new CheckResult(mTid, State.UNREACHABLE, 0, 0, 0, 0, 0, 0,
                        0, 0, false, "检查出错：" + ErrorConvertFactory.getErrorMessage(t)));
            }
        } finally {
            if (sRunning == this) {
                sRunning = null;
            }
        }
    }

    // ------------------------------------------------------------------
    // 检查：1 个请求
    // ------------------------------------------------------------------

    private void doCheck() {
        CacheDao dao = CacheDatabase.getInstance().cacheDao();
        CacheTopicEntity topic = dao.loadTopic(mUid, mTid);
        if (topic == null) {
            notifyCheckResult(new CheckResult(mTid, State.GONE, 0, 0, 0, 0, 0, 0,
                    0, 0, false, "本地没有这个帖子的缓存"));
            return;
        }
        FetchResult fetched = requestPage(1);
        if (fetched.info == null) {
            State state = fetched.gone ? State.GONE : State.UNREACHABLE;
            CacheSyncLog.INSTANCE.recordCheck(mTid, dao.countPosts(mUid, mTid), topic.getRemoteLastModify(),
                    topic.getRemoteLastPost(), 0, 0, 0, state.name(), fetched.message);
            notifyCheckResult(new CheckResult(mTid, state, dao.countPosts(mUid, mTid), 0,
                    topic.getRemoteLastModify(), 0, topic.getRemoteLastPost(), 0,
                    topic.getPageCapacity(), 0, false, fetched.message));
            return;
        }

        ThreadInfo info = fetched.info;
        ThreadPageInfo pageInfo = info.pageInfo;
        int remoteRows = info.totalRows;
        int remoteLastModify = pageInfo == null ? 0 : pageInfo.getLastModify();
        int remoteLastPost = pageInfo == null ? 0 : pageInfo.getLastPost();
        int capacity = info.pageCapacity > 0 ? info.pageCapacity : DEFAULT_PAGE_SIZE;

        int localLastModify = topic.getRemoteLastModify();
        int localLastPost = topic.getRemoteLastPost();

        // 本地真实缓存情况：缓存过几页、一共存了多少楼、末页存了多少。
        // 不能拿 topic.remoteRows 当「本地有多少楼」—— 那是服务端楼层位置数，
        // 只缓存了两页的帖子照样记着 45，缺的页会被这个数藏起来（实测 tid=48003173 就是这情况）。
        List<gov.anzong.androidnga.db.cache.CachePageEntity> localPages = dao.loadPages(mUid, mTid);
        int localPageCount = localPages.size();
        int localPostCount = dao.countPosts(mUid, mTid);
        int maxPage = 0;
        int lastReturned = 0;
        for (gov.anzong.androidnga.db.cache.CachePageEntity item : localPages) {
            if (item.getPage() > maxPage) {
                maxPage = item.getPage();
                lastReturned = item.getReturnedCount();
            }
        }
        int lastPageCount = maxPage > 0 ? dao.loadPosts(mUid, mTid, maxPage).size() : 0;

        // 服务端现在应该有多少页、末页应该有多少楼
        int expectedPages = remoteRows > 0 ? (remoteRows + capacity - 1) / capacity : 0;
        int expectedLastCount = expectedPages > 0
                ? remoteRows - (expectedPages - 1) * capacity
                : 0;

        // 末页比「理论上该有」的少，有两种可能：本地没抓全，或者云端把末页的楼删了。
        // 区分办法看 cache_page.returnedCount：它记的是上次请求这一页时服务端实际返回了几条，
        // 本地条数和它一样，说明上次就只拿到这么多 —— 那就是服务端删楼，不该当成「有新数据」天天提示。
        boolean lastPageComplete = lastReturned > 0 && lastPageCount == lastReturned;
        boolean cloudDeletedFloors = lastPageCount < expectedLastCount && lastPageComplete;

        State state;
        String note = null;
        if (localPageCount == 0) {
            // 本地没缓存过整帖：只建立基线，不提示「有更新」
            state = State.BASELINE;
        } else if (expectedPages > 0 && localPageCount < expectedPages) {
            // 服务端已经有本地没缓存的页了
            state = State.NEW_ROWS;
        } else if (lastPageCount < expectedLastCount && !cloudDeletedFloors) {
            // 末页该有的楼本地不够，且看不出是服务端删楼 —— 按「有新楼层」处理，重新拉一遍就能补齐
            state = State.NEW_ROWS;
        } else if (localLastPost > 0 && remoteLastPost > localLastPost) {
            state = State.NEW_REPLY;
        } else if (localLastModify > 0 && remoteLastModify != localLastModify) {
            state = State.MODIFIED;
        } else {
            state = State.UNCHANGED;
        }
        if (cloudDeletedFloors && state == State.UNCHANGED) {
            note = "末页 " + lastPageCount + " 楼少于应有的 " + expectedLastCount + " 楼，且与上次服务端返回一致，按云端删楼处理";
        }

        // 第 1 页既然已经拿到了，顺手比对一下有没有正文变化（只读，不落库）
        int changed = 0;
        boolean checked = false;
        List<CachePostEntity> localPageOne = dao.loadPosts(mUid, mTid, 1);
        if (!localPageOne.isEmpty()) {
            checked = true;
            Map<Integer, String> remoteHashByLou = new HashMap<>();
            for (ThreadPostInfo post : info.postInfoList) {
                remoteHashByLou.put(post.lou, ContentNormalizer.INSTANCE.hash(post.rawContent));
            }
            for (CachePostEntity local : localPageOne) {
                String remoteHash = remoteHashByLou.get(local.getLou());
                String localHash = local.getContentHash() != null
                        ? local.getContentHash()
                        : ContentNormalizer.INSTANCE.hash(local.getRawContent());
                if (remoteHash != null && localHash != null && !remoteHash.equals(localHash)) {
                    changed++;
                }
            }
        }

        // 只记帖子级信号，当作下次比对的基线；不动楼层正文
        dao.updateRemoteHeader(mUid, mTid, remoteRows, remoteLastModify, remoteLastPost,
                capacity, System.currentTimeMillis());
        // 响应里带着发帖人/最后回复人，顺手把库里空着的补上，我的缓存列表才有这两栏
        ThreadPageInfo headerInfo = info.pageInfo;
        dao.fillTopicHeaderMeta(mUid, mTid,
                headerInfo == null ? null : headerInfo.getAuthor(),
                headerInfo == null ? null : headerInfo.getLastPoster(),
                headerInfo == null ? 0 : headerInfo.getPostDate());

        CacheSyncLog.INSTANCE.recordCheck(mTid, localPostCount, localLastModify, localLastPost,
                remoteRows, remoteLastModify, remoteLastPost, state.name(), note);

        notifyCheckResult(new CheckResult(mTid, state, localPostCount, remoteRows,
                localLastModify, remoteLastModify, localLastPost, remoteLastPost,
                capacity, changed, checked, note));
    }

    // ------------------------------------------------------------------
    // 逐页核对
    // ------------------------------------------------------------------

    private void doVerify() {
        CacheDao dao = CacheDatabase.getInstance().cacheDao();
        CacheTopicEntity topic = dao.loadTopic(mUid, mTid);
        if (topic == null) {
            notifyVerifyFinished(new VerifyResult(mTid, 0, 0, 0, 0, 0, "本地没有这个帖子的缓存"));
            return;
        }
        List<gov.anzong.androidnga.db.cache.CachePageEntity> cachedPages = dao.loadPages(mUid, mTid);
        if (cachedPages.isEmpty()) {
            notifyVerifyFinished(new VerifyResult(mTid, 0, 0, 0, 0, 0, "本地没有可核对的页"));
            return;
        }

        // 先用第 1 页拿真实的楼层位置总数与页容量：这两个决定每一页的 lou 区间，
        // 也决定「末页到哪儿为止」。只做核对、不负责补页——新页由整帖缓存任务补。
        FetchResult first = requestPage(1);
        if (first.info == null) {
            CacheSyncLog.INSTANCE.recordCheck(mTid, topic.getRemoteRows(), topic.getRemoteLastModify(),
                    topic.getRemoteLastPost(), 0, 0, 0,
                    first.gone ? State.GONE.name() : State.UNREACHABLE.name(), first.message);
            notifyVerifyFinished(new VerifyResult(mTid, 0, 0, 0, 0, 0,
                    first.message == null ? "第 1 页请求失败" : first.message));
            return;
        }

        ThreadInfo firstInfo = first.info;
        ThreadPageInfo pageInfo = firstInfo.pageInfo;
        int remoteRows = firstInfo.totalRows;
        int capacity = firstInfo.pageCapacity > 0 ? firstInfo.pageCapacity : DEFAULT_PAGE_SIZE;
        int remoteLastModify = pageInfo == null ? 0 : pageInfo.getLastModify();
        int remoteLastPost = pageInfo == null ? 0 : pageInfo.getLastPost();
        int totalPages = remoteRows > 0 ? (remoteRows + capacity - 1) / capacity : cachedPages.size();

        dao.updateRemoteHeader(mUid, mTid, remoteRows, remoteLastModify, remoteLastPost,
                capacity, System.currentTimeMillis());
        // 同上：核对时拿到的发帖人/最后回复人只用来补空值
        dao.fillTopicHeaderMeta(mUid, mTid,
                pageInfo == null ? null : pageInfo.getAuthor(),
                pageInfo == null ? null : pageInfo.getLastPoster(),
                pageInfo == null ? 0 : pageInfo.getPostDate());

        int verifiedPages = 0;
        int failedPages = 0;
        int missing = 0;
        int changed = 0;
        int added = 0;

        // 第 1 页：只有本地存过这一页才写回；没存过就不写，避免把「核对」变成「补缓存」
        if (containsPage(cachedPages, 1)) {
            PageStats stats = persistAndDiff(dao, 1, firstInfo);
            verifiedPages++;
            missing += stats.missingCount + stats.alreadyDeletedCount;
            changed += stats.changedCount;
            added += stats.newCount;
        }

        for (gov.anzong.androidnga.db.cache.CachePageEntity cached : cachedPages) {
            if (mCancelled) {
                break;
            }
            int page = cached.getPage();
            if (page == 1) {
                continue;
            }
            FetchResult result = requestPage(page);
            if (result.info == null) {
                failedPages++;
                // 帖子被删/无权限，后面的页也没必要再试
                if (result.gone) {
                    break;
                }
                continue;
            }
            PageStats pageStats = persistAndDiff(dao, page, result.info);
            verifiedPages++;
            missing += pageStats.missingCount;
            changed += pageStats.changedCount;
            added += pageStats.newCount;
            notifyVerifyProgress(page, verifiedPages, cachedPages.size());
            sleepWithJitter();
        }

        notifyVerifyFinished(new VerifyResult(mTid, verifiedPages, failedPages, missing, changed, added,
                buildVerifyMessage(verifiedPages, failedPages, changed, missing, added, totalPages)));
    }

    private static String buildVerifyMessage(int verifiedPages, int failedPages, int changed, int missing,
                                             int added, int totalPages) {
        StringBuilder sb = new StringBuilder("核对完成：").append(verifiedPages).append(" 页");
        if (totalPages > verifiedPages) {
            sb.append("（全帖 ").append(totalPages).append(" 页，未缓存的页未核对）");
        }
        if (failedPages > 0) {
            sb.append("，失败 ").append(failedPages).append(" 页");
        }
        if (changed > 0) {
            sb.append("，正文有改动 ").append(changed).append(" 楼");
        }
        if (missing > 0) {
            sb.append("，云端已不存在 ").append(missing).append(" 楼");
        }
        if (added > 0) {
            sb.append("，新增 ").append(added).append(" 楼");
        }
        return sb.toString();
    }

    private static boolean containsPage(List<gov.anzong.androidnga.db.cache.CachePageEntity> pages, int page) {
        for (gov.anzong.androidnga.db.cache.CachePageEntity item : pages) {
            if (item.getPage() == page) {
                return true;
            }
        }
        return false;
    }

    private static class PageStats {
        int missingCount;
        int alreadyDeletedCount;
        int changedCount;
        int newCount;
        int restoredCount;

        List<Integer> missingLous = new ArrayList<>();
    }

    /**
     * 落一页并统计差异。差异判定都发生在写库那一刻（合并规则里已经按哈希/ lou 比过），
     * 这里读回前后两份做数量统计，同时把这一页的结果写进分析日志。
     */
    private PageStats persistAndDiff(CacheDao dao, int page, ThreadInfo info) {
        PageStats stats = new PageStats();
        List<CachePostEntity> before = dao.loadPosts(mUid, mTid, page);
        Map<Integer, CachePostEntity> beforeByLou = new HashMap<>();
        for (CachePostEntity item : before) {
            beforeByLou.put(item.getLou(), item);
        }
        Set<Integer> beforeLous = new HashSet<>(beforeByLou.keySet());

        ArticleListParam param = new ArticleListParam();
        param.tid = mTid;
        param.page = page;
        ArticleBrowseStore.INSTANCE.persist(param, info);

        List<CachePostEntity> after = dao.loadPosts(mUid, mTid, page);
        Set<Integer> afterLous = new HashSet<>();
        for (CachePostEntity item : after) {
            afterLous.add(item.getLou());
            CachePostEntity old = beforeByLou.get(item.getLou());
            if (old == null) {
                stats.newCount++;
                continue;
            }
            if (item.getPreviousRawContent() != null && !item.getPreviousRawContent().equals(old.getPreviousRawContent())) {
                // previousRawContent 是这次合并新写进去的「改动前原文」，说明这一楼正文比之前变了
                stats.changedCount++;
            }
            if (item.getRemoteDeleted() && !old.getRemoteDeleted()) {
                stats.missingCount++;
                stats.missingLous.add(item.getLou());
            } else if (item.getRemoteDeleted()) {
                stats.alreadyDeletedCount++;
            }
            if (!item.getRemoteDeleted() && old.getRemoteDeleted()) {
                stats.restoredCount++;
            }
        }

        int capacity = info.pageCapacity > 0 ? info.pageCapacity : DEFAULT_PAGE_SIZE;
        int louStart = (page - 1) * capacity;
        int louEnd = info.totalRows > 0 ? Math.min(page * capacity - 1, info.totalRows - 1) : page * capacity - 1;
        int expected = Math.max(0, louEnd - louStart + 1);
        CacheSyncLog.INSTANCE.recordPageVerify(mTid, page, louStart, louEnd, expected,
                info.returnedRows, stats.missingLous, stats.changedCount,
                (int) before.stream().filter(p -> p.getPreviousRawContent() != null).count(),
                stats.restoredCount);
        return stats;
    }

    // ------------------------------------------------------------------
    // 请求
    // ------------------------------------------------------------------

    private static class FetchResult {
        ThreadInfo info;
        boolean gone;
        String message;
    }

    private FetchResult requestPage(int page) {
        FetchResult result = new FetchResult();
        ArticleListModel model = new ArticleListModel();
        ArticleListParam param = new ArticleListParam();
        param.tid = mTid;
        param.page = page;
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicReference<FetchResult> holder = new AtomicReference<>();
        model.fetchPageForCache(param, new OnHttpCallBack<ThreadInfo>() {
            @Override
            public void onSuccess(ThreadInfo data) {
                FetchResult ok = new FetchResult();
                ok.info = data;
                holder.set(ok);
                latch.countDown();
            }

            @Override
            public void onError(String msg, Throwable t) {
                FetchResult failed = new FetchResult();
                failed.message = msg;
                failed.gone = isGoneMessage(msg) || isGoneMessage(t == null ? null : t.getMessage());
                holder.set(failed);
                latch.countDown();
            }
        });
        if (holder.get() == null) {
            try {
                if (!latch.await(REQUEST_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                    result.message = "请求超时";
                    return result;
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                result.message = "请求被中断";
                return result;
            }
        }
        FetchResult fetched = holder.get();
        if (fetched == null) {
            result.message = "请求失败";
            return result;
        }
        if (fetched.info == null && fetched.message == null) {
            fetched.message = "请求失败";
            fetched.gone = false;
        }
        return fetched;
    }

    /** 服务端明确说帖子没了才判 GONE，网络异常一律当「这次判断不了」 */
    private static boolean isGoneMessage(String message) {
        if (message == null) {
            return false;
        }
        return message.contains("不存在")
                || message.contains("已删除")
                || message.contains("被删除")
                || message.contains("无权")
                || message.contains("权限")
                || message.contains("主题被")
                || message.contains("隐藏");
    }

    private void sleepWithJitter() {
        try {
            Thread.sleep(ThreadLocalRandom.current().nextInt(PAGE_INTERVAL_MIN_MS, PAGE_INTERVAL_MAX_MS + 1));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void notifyCheckResult(CheckResult result) {
        Listener listener = mListener;
        if (listener != null) {
            mMainHandler.post(() -> listener.onCheckResult(result));
        }
    }

    private void notifyVerifyProgress(int page, int current, int total) {
        Listener listener = mListener;
        if (listener != null) {
            mMainHandler.post(() -> listener.onVerifyProgress(page, current, total));
        }
    }

    private void notifyVerifyFinished(VerifyResult result) {
        Listener listener = mListener;
        if (listener != null) {
            mMainHandler.post(() -> listener.onVerifyFinished(result));
        }
    }
}
