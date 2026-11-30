package sp.phone.task;

import android.os.Handler;
import android.os.Looper;

import com.client.androidnga.core.data.model.ThreadInfo;
import com.client.androidnga.core.data.model.ThreadPageInfo;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import gov.anzong.androidnga.account.AccountDataScope;
import gov.anzong.androidnga.db.cache.CacheDao;
import gov.anzong.androidnga.db.cache.CacheDatabase;
import gov.anzong.androidnga.db.cache.CacheEntityMapper;
import gov.anzong.androidnga.db.cache.CachePageEntity;
import gov.anzong.androidnga.db.cache.CachePostEntity;
import gov.anzong.androidnga.db.cache.CacheTopicEntity;
import gov.anzong.androidnga.http.OnHttpCallBack;
import sp.phone.mvp.model.ArticleListModel;
import sp.phone.param.ArticleListParam;

/**
 * 整帖缓存任务。
 *
 * 产品口径（与讨论结论一致）：
 * 1. 已缓存的非末页永不重取；已缓存的末页只请求一次，新 pid 追加、旧 pid 的正文原样冻结。
 * 2. 没有任何缓存时，第 1 页兼作探测页，用它拿到每页楼层数与全帖总楼层数，再推算总页数。
 * 3. 请求严格串行，页间 400~600ms 随机抖动，避免瞬时并发被服务端拒绝。
 * 4. 单页失败按 5s / 12s / 25s 退避重试；重试耗尽仍失败记一次连续失败，连续 3 页失败即熔断，
 *    已写入的页不受影响，下次再点「缓存本帖」会从缺页处继续。
 * 5. 任务跑在独立线程，不绑 Fragment 生命周期：切走页面、锁屏、切后台都不会中断。
 * 6. 估算超过 40 页时先回调给界面确认，避免一次任务发起过多请求。
 */
public class TopicCacheTask {

    /** 每页楼层的兜底值：账号设置通常是 20，缓存页不足一页时不能拿它算总页数 */
    private static final int DEFAULT_PAGE_SIZE = 20;

    private static final long[] RETRY_BACKOFF_MS = {5_000L, 12_000L, 25_000L};

    private static final int MAX_CONSECUTIVE_PAGE_FAILURES = 3;

    private static final int CONFIRM_PAGE_THRESHOLD = 40;

    /**
     * 楼层数上限。超过这个数的帖子（典型是几万回复的热帖、广告贴）不主动缓存：
     * 逐页请求耗时极长，落库体积也大，统计和日常使用都没必要整帖留存。
     */
    public static final int MAX_POSTS_FOR_CACHE = 500;

    private static final long REQUEST_TIMEOUT_MS = 30_000L;

    private static final long CONFIRM_TIMEOUT_MS = 120_000L;

    private static final int PAGE_INTERVAL_MIN_MS = 400;

    private static final int PAGE_INTERVAL_MAX_MS = 600;

    private static volatile TopicCacheTask sRunning;

    public interface Listener {

        /** 探测完成，参数是已缓存页数与预计总页数 */
        void onPrepared(int cachedPages, int totalPages);

        /** 每写完一页回调一次 */
        void onProgress(int page, int cachedPages, int totalPages);

        /** 页数或楼数超过阈值，需要界面确认是否继续；totalRows 小于 0 表示探测不到总楼数 */
        void onNeedConfirm(int totalPages, int totalRows, ConfirmCallback callback);

        void onFinished(boolean cancelled, int cachedPages, String message);
    }

    public interface ConfirmCallback {

        void confirm(boolean proceed);
    }

    private final int mTid;

    /** 任务启动时的账号；缓存过程中切号也不会把内容写到新账号 */
    private final String mUid;

    private final Handler mMainHandler = new Handler(Looper.getMainLooper());

    private volatile Listener mListener;

    private volatile boolean mCancelled;

    private TopicCacheTask(int tid, Listener listener) {
        mTid = tid;
        mUid = AccountDataScope.INSTANCE.currentUid();
        mListener = listener;
    }

    public static TopicCacheTask start(int tid, Listener listener) {
        TopicCacheTask task = new TopicCacheTask(tid, listener);
        sRunning = task;
        Thread thread = new Thread(task::runTask, "topic-cache-" + tid);
        thread.start();
        return task;
    }

    public static boolean isRunning() {
        return sRunning != null;
    }

    /** 界面销毁时摘掉回调，任务本身继续跑；下次进页面再读库即可看到结果 */
    public void setListener(Listener listener) {
        mListener = listener;
    }

    public void cancel() {
        mCancelled = true;
    }

    private void runTask() {
        int cachedPages = 0;
        // 这次任务往库里多写进去多少楼，补全半页、追加末页、拉新页都算
        int addedPosts = 0;
        try {
            CacheDao dao = CacheDatabase.getInstance().cacheDao();
            ArticleListModel model = new ArticleListModel();

            List<CachePageEntity> cached = dao.loadPages(mUid, mTid);
            cachedPages = cached.size();

            int maxCached = 0;
            int totalRows = 0;
            int pageSize = 0;
            // 页容量以服务端给过的值为准（上次缓存时记下的 __R__ROWS_PAGE），
            // 拿不到再看已缓存页的实际条数，最后才退回 20
            CacheTopicEntity cachedTopic = dao.loadTopic(mUid, mTid);
            if (cachedTopic != null && cachedTopic.getPageCapacity() > 0) {
                pageSize = cachedTopic.getPageCapacity();
            }
            for (CachePageEntity item : cached) {
                maxCached = Math.max(maxCached, item.getPage());
                totalRows = Math.max(totalRows, item.getTotalRows());
                if (pageSize <= 0) {
                    pageSize = Math.max(pageSize, dao.loadPosts(mUid, mTid, item.getPage()).size());
                }
            }
            if (pageSize <= 0) {
                // 只缓存过末页时，页内楼层数会明显偏小，不能拿它推算总页数
                pageSize = DEFAULT_PAGE_SIZE;
            }

            int totalPages = totalRows > 0 ? ceilPages(totalRows, pageSize) : 0;
            int anchor = 0;

            if (cached.isEmpty()) {
                // 第 1 页兼作探测页：拿每页楼层数与全帖总楼层数
                ThreadInfo first = requestWithRetry(model, 1);
                if (first == null) {
                    finish(false, 0, "第 1 页请求失败，已停止");
                    return;
                }
                if (first.postInfoList == null || first.postInfoList.isEmpty()) {
                    finish(false, 0, "第 1 页没有数据，已停止");
                    return;
                }
                pageSize = first.pageCapacity > 0 ? first.pageCapacity
                        : Math.max(first.postInfoList.size(), DEFAULT_PAGE_SIZE);
                totalRows = first.totalRows;
                totalPages = totalRows > 0 ? ceilPages(totalRows, pageSize) : 1;
                saveFull(dao, 1, first);
                addedPosts += dao.loadPosts(mUid, mTid, 1).size();
                anchor = 1;
                cachedPages = 1;
            } else if (totalPages <= maxCached) {
                // 已缓存的最大页就是当时的末页：请求一次探测有没有新楼层或新页，只追加不覆盖
                ThreadInfo last = requestWithRetry(model, maxCached);
                if (last == null) {
                    finish(false, cachedPages, "末页探测失败，现有缓存已保留");
                    return;
                }
                int beforeCount = dao.loadPosts(mUid, mTid, maxCached).size();
                appendLast(dao, maxCached, last);
                addedPosts += Math.max(0, dao.loadPosts(mUid, mTid, maxCached).size() - beforeCount);
                totalRows = Math.max(totalRows, last.totalRows);
                totalPages = totalRows > 0 ? ceilPages(totalRows, pageSize) : maxCached;
                anchor = maxCached;
            }

            if (totalPages <= 0) {
                totalPages = Math.max(maxCached, 1);
            }

            if ((totalRows > MAX_POSTS_FOR_CACHE || totalPages > CONFIRM_PAGE_THRESHOLD)
                    && !confirmLargeTask(totalPages, totalRows)) {
                finish(true, cachedPages, "已取消");
                return;
            }
            notifyPrepared(cachedPages, totalPages);

            int consecutiveFailures = 0;
            for (int page = 1; page <= totalPages; page++) {
                if (mCancelled) {
                    break;
                }
                if (page == anchor) {
                    continue;
                }
                boolean alreadyCached = containsPage(cached, page);
                if (alreadyCached) {
                    // 已缓存的页默认冻结，但「条数不够」要补：上次缓存中途被掐断、或者旧版本只存了半页，
                    // 都会留下一条不满的页，光看「这页存在」就跳过会永远补不齐。
                    int expected = expectedCountFor(page, totalRows, pageSize);
                    int actual = dao.loadPosts(mUid, mTid, page).size();
                    int lastReturned = returnedCountOf(cached, page);
                    if (expected <= 0 || actual >= expected) {
                        continue;
                    }
                    // 上次请求服务端就只返回这么多，说明是云端删楼而不是本地缺，别反复重取
                    if (lastReturned > 0 && actual == lastReturned) {
                        continue;
                    }
                }
                ThreadInfo data = requestWithRetry(model, page);
                if (data == null) {
                    consecutiveFailures++;
                    if (consecutiveFailures >= MAX_CONSECUTIVE_PAGE_FAILURES) {
                        break;
                    }
                    continue;
                }
                consecutiveFailures = 0;
                if (data.postInfoList == null || data.postInfoList.isEmpty()) {
                    // 已经越过真实页数，服务端给了空页，直接收尾
                    break;
                }
                int beforeCount = alreadyCached ? dao.loadPosts(mUid, mTid, page).size() : 0;
                saveFull(dao, page, data);
                int afterCount = dao.loadPosts(mUid, mTid, page).size();
                // 这一页这次多出来的楼层就是「新增」，补全半页和追加末页都会算进来
                addedPosts += Math.max(0, afterCount - beforeCount);
                // 事务正常返回即代表本页已落库，直接用这份刚写入的对象计数，不再回查。
                if (!alreadyCached) {
                    cachedPages++;
                }
                if (data.totalRows > 0) {
                    int newTotal = ceilPages(data.totalRows, pageSize);
                    if (newTotal > totalPages) {
                        // 缓存途中帖子又涨了页，跟着继续补
                        totalPages = newTotal;
                    }
                }
                notifyProgress(page, cachedPages, totalPages);
                sleepWithJitter();
            }

            if (mCancelled) {
                finish(true, cachedPages, "已取消，已缓存的内容保留");
                return;
            }
            // 收尾：按全帖楼层数把每页的 lou 区间补齐。被冻结、没重取的页也会在这里拿到区间，
            // 之后想按区间核对「哪一层没了」才有依据；returnedCount 不动（那列只在真请求过该页时才有意义）。
            if (totalRows > 0 && pageSize > 0) {
                for (CachePageEntity item : dao.loadPages(mUid, mTid)) {
                    int start = (item.getPage() - 1) * pageSize;
                    int end = Math.min(item.getPage() * pageSize - 1, totalRows - 1);
                    int expected = Math.max(0, end - start + 1);
                    dao.updatePageRange(mUid, mTid, item.getPage(), totalRows, start, end, expected,
                            System.currentTimeMillis());
                }
            }
            int realPages = dao.loadPages(mUid, mTid).size();
            dao.updatePageCount(mUid, mTid, realPages);
            String doneMessage = "缓存完成，共 " + realPages + " 页";
            if (addedPosts > 0) {
                doneMessage += "，新增 " + addedPosts + " 楼";
            }
            finish(false, realPages, doneMessage);
        } catch (Throwable e) {
            e.printStackTrace();
            finish(false, cachedPages, "缓存出错：" + e.getMessage());
        } finally {
            if (sRunning == this) {
                sRunning = null;
            }
        }
    }

    /**
     * 请求一页，失败按 5s / 12s / 25s 退避重试，全部失败才返回 null。
     */
    private ThreadInfo requestWithRetry(ArticleListModel model, int page) {
        for (int attempt = 0; attempt <= RETRY_BACKOFF_MS.length; attempt++) {
            if (mCancelled) {
                return null;
            }
            ThreadInfo data = requestOnce(model, page);
            if (data != null) {
                return data;
            }
            if (attempt < RETRY_BACKOFF_MS.length) {
                sleepQuietly(RETRY_BACKOFF_MS[attempt]);
            }
        }
        return null;
    }

    private ThreadInfo requestOnce(ArticleListModel model, int page) {
        ArticleListParam param = new ArticleListParam();
        param.tid = mTid;
        param.page = page;
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicReference<ThreadInfo> result = new AtomicReference<>();
        model.fetchPageForCache(param, new OnHttpCallBack<ThreadInfo>() {
            @Override
            public void onSuccess(ThreadInfo data) {
                result.set(data);
                latch.countDown();
            }

            @Override
            public void onError(String msg, Throwable t) {
                latch.countDown();
            }
        });
        try {
            if (!latch.await(REQUEST_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                return null;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
        return result.get();
    }

    /** 未缓存页：完整写入，同 pid 按合并规则保留更完整的那份 */
    private void saveFull(CacheDao dao, int page, ThreadInfo info) {
        // 索引上的页数取「已有页数」和「这一页的页码」里的大者：补半页时这一页早就存在，
        // 拿「页数 + 1」会把页数虚报出去（真实页数最后由 updatePageCount 覆盖）
        int pageCount = Math.max(dao.loadPages(mUid, mTid).size(), page);
        CacheTopicEntity topic = buildTopic(dao, pageCount, info);
        CachePageEntity pageEntity = CacheEntityMapper.INSTANCE.toPageEntity(mTid, page, info, mUid);
        dao.savePage(topic, pageEntity, mapPosts(page, info), false);
    }

    /** 已缓存的末页：只追加新 pid，旧楼正文保持首次缓存时的样子 */
    private void appendLast(CacheDao dao, int page, ThreadInfo info) {
        int pageCount = Math.max(dao.loadPages(mUid, mTid).size(), 1);
        CacheTopicEntity topic = buildTopic(dao, pageCount, info);
        CachePageEntity pageEntity = CacheEntityMapper.INSTANCE.toPageEntity(mTid, page, info, mUid);
        dao.appendPagePosts(topic, pageEntity, mapPosts(page, info));
    }

    /**
     * Kotlin 侧 toPostEntities 的参数是非空类型，这里兜一下 null，
     * 免得服务端异常数据让整条缓存任务因为一次空列表直接崩掉。
     */
    private List<CachePostEntity> mapPosts(int page, ThreadInfo info) {
        List<com.client.androidnga.core.data.model.ThreadPostInfo> posts = info.postInfoList;
        if (posts == null) {
            posts = java.util.Collections.emptyList();
        }
        return CacheEntityMapper.INSTANCE.toPostEntities(mTid, page, posts, mUid);
    }

    private CacheTopicEntity buildTopic(CacheDao dao, int pageCount, ThreadInfo info) {
        ThreadPageInfo pageInfo = info.pageInfo;
        if (pageInfo == null) {
            CacheTopicEntity old = dao.loadTopic(mUid, mTid);
            if (old != null) {
                pageInfo = CacheEntityMapper.INSTANCE.toPageInfo(old);
            }
        }
        if (pageInfo != null) {
            // 顺手把这次的 __ROWS / 页容量 / lastmodify / lastpost 记到索引上，下次点开缓存帖检查更新时当基线
            return CacheEntityMapper.INSTANCE.toTopicEntity(pageInfo, pageCount, true, mUid,
                    info.totalRows, info.pageCapacity);
        }
        return CacheEntityMapper.INSTANCE.emptyTopic(mTid, pageCount, true, mUid);
    }

    private int ceilPages(int totalRows, int pageSize) {
        if (pageSize <= 0) {
            return 0;
        }
        return (int) Math.ceil(totalRows / (double) pageSize);
    }

    /** 这一页理论上该有多少楼：非末页是整页容量，末页按 __ROWS 余数算 */
    private int expectedCountFor(int page, int totalRows, int pageSize) {
        if (totalRows <= 0 || pageSize <= 0) {
            return 0;
        }
        int start = (page - 1) * pageSize;
        return Math.max(0, Math.min(pageSize, totalRows - start));
    }

    /** 上次请求这一页时服务端实际返回了几条；旧数据没记过这个值是 0 */
    private int returnedCountOf(List<CachePageEntity> cached, int page) {
        for (CachePageEntity item : cached) {
            if (item.getPage() == page) {
                return item.getReturnedCount();
            }
        }
        return 0;
    }

    private boolean containsPage(List<CachePageEntity> cached, int page) {
        for (CachePageEntity item : cached) {
            if (item.getPage() == page) {
                return true;
            }
        }
        return false;
    }

    private void sleepWithJitter() {
        sleepQuietly(ThreadLocalRandom.current().nextInt(PAGE_INTERVAL_MIN_MS, PAGE_INTERVAL_MAX_MS + 1));
    }

    /** 分段睡眠，取消能在一小段内生效 */
    private void sleepQuietly(long millis) {
        long end = System.currentTimeMillis() + millis;
        while (!mCancelled) {
            long remain = end - System.currentTimeMillis();
            if (remain <= 0) {
                return;
            }
            try {
                Thread.sleep(Math.min(remain, 200));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private boolean confirmLargeTask(int totalPages, int totalRows) {
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicBoolean proceed = new AtomicBoolean(false);
        mMainHandler.post(() -> {
            Listener listener = mListener;
            if (listener == null) {
                // 界面已经销毁，没人能确认，按继续处理
                proceed.set(true);
                latch.countDown();
            } else {
                listener.onNeedConfirm(totalPages, totalRows, result -> {
                    proceed.set(result);
                    latch.countDown();
                });
            }
        });
        try {
            if (!latch.await(CONFIRM_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                return false;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
        return proceed.get();
    }

    private void notifyPrepared(int cachedPages, int totalPages) {
        Listener listener = mListener;
        if (listener != null) {
            mMainHandler.post(() -> listener.onPrepared(cachedPages, totalPages));
        }
    }

    private void notifyProgress(int page, int cachedPages, int totalPages) {
        Listener listener = mListener;
        if (listener != null) {
            mMainHandler.post(() -> listener.onProgress(page, cachedPages, totalPages));
        }
    }

    private void finish(boolean cancelled, int cachedPages, String message) {
        Listener listener = mListener;
        if (listener != null) {
            mMainHandler.post(() -> listener.onFinished(cancelled, cachedPages, message));
        }
    }
}
