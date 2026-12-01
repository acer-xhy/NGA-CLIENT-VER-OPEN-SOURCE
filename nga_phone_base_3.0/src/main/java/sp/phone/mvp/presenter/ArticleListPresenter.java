package sp.phone.mvp.presenter;

import android.content.Intent;
import android.os.Bundle;
import android.util.ArrayMap;

import com.client.androidnga.core.data.model.ThreadInfo;
import com.client.androidnga.core.data.model.ThreadPostInfo;
import com.client.androidnga.core.parse.ThreadInfoParse;
import com.justwen.androidnga.base.activity.ARouterConstants;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import gov.anzong.androidnga.R;
import gov.anzong.androidnga.Utils;
import gov.anzong.androidnga.account.AccountDataScope;
import gov.anzong.androidnga.account.RequestSession;
import gov.anzong.androidnga.activity.fragment.ForumWebFragment;
import gov.anzong.androidnga.base.util.ContextUtils;
import gov.anzong.androidnga.base.util.PreferenceUtils;
import gov.anzong.androidnga.base.util.ToastUtils;
import gov.anzong.androidnga.db.cache.ArticleBrowseStore;
import gov.anzong.androidnga.db.cache.PerfTrace;
import gov.anzong.androidnga.db.cache.QuoteBackfill;
import gov.anzong.androidnga.http.OnHttpCallBack;
import gov.anzong.androidnga.service.HtmlConfigService;
import io.reactivex.Maybe;
import io.reactivex.android.schedulers.AndroidSchedulers;
import io.reactivex.schedulers.Schedulers;
import sp.phone.common.UserManager;
import sp.phone.common.UserManagerImpl;
import sp.phone.mvp.contract.ArticleListContract;
import sp.phone.mvp.model.ArticleListModel;
import sp.phone.param.ArticleListParam;
import sp.phone.rxjava.BaseSubscriber;
import sp.phone.rxjava.RxUtils;
import sp.phone.task.LikeTask;
import sp.phone.ui.fragment.ArticleListFragment;
import sp.phone.util.ARouterUtils;
import sp.phone.util.FunctionUtils;
import sp.phone.util.StringUtils;

/**
 * Created by Justwen on 2017/11/22.
 */

public class ArticleListPresenter extends BasePresenter<ArticleListFragment, ArticleListModel> implements ArticleListContract.Presenter {

    private LikeTask mLikeTask;

    private ThreadInfo mThreadData;

    private ArticleListParam mRequestParam;

    private final Map<String, String> mHeaderMap = new ArrayMap<>();

    private boolean mUserCompatMode = false;

    /** 这一页是否已经发起过加载：onResume 与横滑预加载共用，避免同一页重复请求 */
    private boolean mLoadStarted = false;

    /**
     * 本次加载所属的账号。发起时锁定，结果回来时比对：
     * 账号变了就丢弃，既不显示也不写库，避免旧账号的结果落到新账号的缓存里。
     */
    private final RequestSession mRequestSession = new RequestSession();

    /** 结果还是不是发起时那个账号；不是就整条丢掉 */
    private boolean isStaleResult() {
        return !mRequestSession.isCurrent(AccountDataScope.INSTANCE.currentUid());
    }

    private void beginRequestSession() {
        mRequestSession.begin(AccountDataScope.INSTANCE.currentUid());
    }

    /** 这一页已经发起过反查的引用 pid，避免同一个引用反复请求 */
    private final Set<Integer> mQuoteBackfillRequested = new HashSet<>();

    private int traceTid() {
        return mRequestParam == null ? 0 : mRequestParam.tid;
    }

    private int tracePage() {
        return mRequestParam == null ? 0 : mRequestParam.page;
    }

    /**
     * 排查用：把一页里和附件相关的关键形态压成一行，方便在 perf 日志里逐步对比。
     *
     * 看的是三件事：`host` 是拼附件地址用的主机，`f0` 是 0 楼渲染 HTML 的长度
     * （非空就会被当成 WebView 渲染的输入），`a0` 是 0 楼解析出来的附件条数。
     * 只要某一步把 f0 从「无附件」的旧值带下去，就能在这条日志上看出是哪一步。
     */
    private static String describe(ThreadInfo info) {
        if (info == null || info.postInfoList == null || info.postInfoList.isEmpty()) {
            return "posts=0";
        }
        ThreadPostInfo first = info.postInfoList.get(0);
        int attach = first == null || first.attachInfo == null ? -1 : first.attachInfo.size();
        int formatLen = first == null || first.formatHtml == null ? -1 : first.formatHtml.length();
        int rawLen = first == null || first.rawContent == null ? -1 : first.rawContent.length();
        String host = info.basicInfo == null ? "null" : String.valueOf(info.basicInfo.attachHost);
        return "posts=" + info.postInfoList.size() + " host=" + host
                + " f0=" + formatLen + " a0=" + attach + " r0=" + rawLen;
    }

    private class ArticleCallback implements OnHttpCallBack<ThreadInfo> {
        @Override
        public void onError(String text) {
            PerfTrace.INSTANCE.mark("net.error", traceTid(), tracePage(), "text=" + text);
            if (mBaseView != null) {
                mBaseView.hideLoadingView();
                mBaseView.setRefreshing(false);
                if (isStaleResult()) {
                    // 账号已切换：结果属于上一个账号，转圈收掉，但不再提示也不再渲染
                    return;
                }
                mBaseView.showToast(text);
            }
        }

        @Override
        public void onError(String msg, Throwable t) {
            String code = "";
            if (t instanceof retrofit2.HttpException) {
                code = "http=" + ((retrofit2.HttpException) t).code();
            }
            PerfTrace.INSTANCE.mark("net.error", traceTid(), tracePage(),
                    code + " type=" + (t == null ? "null" : t.getClass().getSimpleName()) + " msg=" + msg);
            if (isStaleResult()) {
                if (mBaseView != null) {
                    mBaseView.hideLoadingView();
                    mBaseView.setRefreshing(false);
                }
                return;
            }
            if (mBaseView != null && t instanceof ArticleListModel.ServerException) {
                if (PreferenceUtils.getData(ContextUtils.getString(gov.anzong.androidnga.common.R.string.pref_show_with_app_api), false)) {
                    mBaseModel.loadPageWithAppApi(mRequestParam, mHeaderMap,  mAppApiCallback);
                } else if (PreferenceUtils.getData(ContextUtils.getString(gov.anzong.androidnga.common.R.string.pref_show_with_webview), true)) {
                    onError(msg);
                    showWithWebView();
                }
            } else {
                onError(msg);
            }
        }

        @Override
        public void onSuccess(ThreadInfo data) {
            // 排查用：结果到底有没有回来、回来时是不是已经被判成上一个账号的数据。
            // 之前这条路径唯一的出口是「静默 return」，日志里只剩下 net.request，看不出结果去向。
            boolean stale = isStaleResult();
            if (PerfTrace.INSTANCE.enabled()) {
                PerfTrace.INSTANCE.mark("net.ok", traceTid(), tracePage(),
                        "stale=" + stale + " view=" + (mBaseView != null) + " " + describe(data));
            }
            if (stale) {
                // 账号已切换：不记 mThreadData、不上屏、不触发引用反查
                if (mBaseView != null) {
                    mBaseView.hideLoadingView();
                    mBaseView.setRefreshing(false);
                }
                return;
            }
            if (mBaseView != null) {
                mThreadData = data;
                mBaseView.setRefreshing(false);
                // loading 的撤销在 setData 内部按正文首帧对齐，这里不再叠加延迟
                mBaseView.setData(data);
                requestQuoteBackfill(data);
            }
        }
    };

    private class RetryCallback extends ArticleCallback {

        @Override
        public void onError(String msg, Throwable t) {
            if (!(t instanceof ArticleListModel.ServerException) || !retryWithNewAccount()) {
                super.onError(msg, t);
            }
        }
    }

    private final OnHttpCallBack<ThreadInfo> mAppApiCallback = new ArticleCallback() {
        @Override
        public void onError(String msg, Throwable t) {
            if (mBaseView == null || isStaleResult()) {
                return;
            }
            onError(msg);
            if (PreferenceUtils.getData(ContextUtils.getString(gov.anzong.androidnga.common.R.string.pref_show_with_webview), true)) {
                showWithWebView();
            }
        }

        @Override
        public void onSuccess(ThreadInfo data) {
            if (isStaleResult()) {
                super.onSuccess(data);
                return;
            }
            mUserCompatMode = true;
            ToastUtils.success("使用兼容模式打开");
            super.onSuccess(data);
        }
    };

    private final OnHttpCallBack<ThreadInfo> mRetryCallback = new RetryCallback();

    private final OnHttpCallBack<ThreadInfo> mDataCallBack = new ArticleCallback();

    @Override
    protected ArticleListModel onCreateModel() {
        return new ArticleListModel();
    }

    private boolean retryWithNewAccount() {
        if (mBaseView == null) {
            return false;
        }
        int userCount = UserManagerImpl.getInstance().getUserSize();
        String cookie = UserManagerImpl.getInstance().getNextCookie();
        if (userCount < 2 || cookie == null) {
            return false;
        }
        Map<String, String> header = new ArrayMap<>();
        header.put("Cookie", cookie);
        mBaseModel.loadPage(mRequestParam, header, mDataCallBack);
        return true;
    }

    @Override
    public void loadPage(ArticleListParam param) {
        mBaseView.setRefreshing(true);
        beginRequestSession();
        PerfTrace.INSTANCE.mark("net.request", mRequestParam == null ? 0 : mRequestParam.tid,
                mRequestParam == null ? 0 : mRequestParam.page, "src=refresh");
        if (mUserCompatMode) {
            mBaseModel.loadPageWithAppApi(param, mHeaderMap, mAppApiCallback);
        } else {
            mBaseModel.loadPage(param, mHeaderMap, mRetryCallback);
        }
    }

    private void showWithWebView() {
        ARouterUtils.build(ARouterConstants.ACTIVITY_FRAGMENT_TEMPLATE)
                .withString("url", getCurrentUrl())
                .withString("title", mRequestParam.title)
                .withString("fragment", ForumWebFragment.class.getName())
                .navigation(mBaseView.getContext());
        mBaseView.finish();
    }

    private String getCurrentUrl() {
        StringBuilder builder = new StringBuilder();
        builder.append(Utils.getNGAHost()).append("read.php?");
        if (mRequestParam.pid != 0) {
            builder.append("pid=").append(mRequestParam.pid);
        } else {
            builder.append("tid=").append(mRequestParam.tid);
        }
        return builder.toString();
    }

    public ArticleListPresenter(ArticleListParam articleListParam) {
        mRequestParam = articleListParam;
    }

    public ArticleListPresenter() {
    }

    @Override
    public void banThisSB(ThreadPostInfo row) {
        if (row.isAnonymous) {
            mBaseView.showToast(R.string.cannot_add_to_blacklist_cause_anony);
        } else {
            UserManager um = UserManagerImpl.getInstance();
            if (row.isBlocked) {
                row.isBlocked = false;
                um.removeFromBlackList(String.valueOf(row.authorId));
                mBaseView.showToast(R.string.remove_from_blacklist_success);
            } else {
                row.isBlocked = true;
                um.addToBlackList(row.author, String.valueOf(row.authorId));
                mBaseView.showToast(R.string.add_to_blacklist_success);
            }
        }
    }

    @Override
    public void postComment(ArticleListParam param, ThreadPostInfo row) {
        final String quoteRegex = "\\[quote\\]([\\s\\S])*\\[/quote\\]";
        final String replayRegex = "\\[b\\]Reply to \\[pid=\\d+,\\d+,\\d+\\]Reply\\[/pid\\] Post by .+?\\[/b\\]";
        StringBuilder postPrefix = new StringBuilder();
        String content = row.rawContent
                .replaceAll(quoteRegex, "")
                .replaceAll(replayRegex, "");
        final String postTime = row.postDate;
        content = FunctionUtils.checkContent(content);
        content = StringUtils.unEscapeHtml(content);
        final String name = row.author;
        final String uid = String.valueOf(row.authorId);
        String tidStr = String.valueOf(param.tid);
        if (row.pid != 0) {
            postPrefix.append("[quote][pid=")
                    .append(row.pid)
                    .append(',').append(tidStr).append(",").append(param.page)
                    .append("]")// Topic
                    .append("Reply");
            if (row.isAnonymous) {// 是匿名的人
                postPrefix.append("[/pid] [b]Post by [uid=")
                        .append("-1")
                        .append("]")
                        .append(name)
                        .append("[/uid][color=gray](")
                        .append(row.lou)
                        .append("楼)[/color] (");
            } else {
                postPrefix.append("[/pid] [b]Post by [uid=")
                        .append(uid)
                        .append("]")
                        .append(name)
                        .append("[/uid] (");
            }
            postPrefix.append(postTime)
                    .append("):[/b]\n")
                    .append(content)
                    .append("[/quote]\n");
        }

        Bundle bundle = new Bundle();
        bundle.putInt("pid", row.pid);
        bundle.putInt("fid", row.fid);
        bundle.putInt("tid", param.tid);

        String prefix = StringUtils.removeBrTag(postPrefix.toString());
        if (!StringUtils.isEmpty(prefix)) {
            prefix = prefix + "\n";
        }
        mBaseView.showPostCommentDialog(prefix, bundle);
    }

    @Override
    public void postSupportTask(int tid, int pid) {
        postLikeTask(tid, pid, LikeTask.SUPPORT);
    }

    @Override
    public void postOpposeTask(int tid, int pid) {
        postLikeTask(tid, pid, LikeTask.OPPOSE);
    }

    private void postLikeTask(int tid, int pid, int like) {
        if (mLikeTask == null) {
            mLikeTask = new LikeTask();
        }
        mLikeTask.execute(tid, pid, like, new LikeTask.OnLikeResultListener() {
            @Override
            public void onLikeSuccess(int resultPid, int value, String message) {
                android.util.Log.i("LikeDiag", "presenter success pid=" + resultPid + " value=" + value + " like=" + like);
                ToastUtils.success(message);
                // 让列表按服务端返回的状态变化刷新点赞数，避免“点了没变化”
                if (mBaseView != null) {
                    mBaseView.onLikeResult(resultPid, value, message);
                }
            }

            @Override
            public void onLikeFailed(int resultPid, String message) {
                ToastUtils.error(message);
            }
        });
    }

    @Override
    public void quote(ArticleListParam param, ThreadPostInfo row) {
        ThreadPostInfo postInfo = row;
        final String quoteRegex = "\\[quote\\]([\\s\\S])*\\[/quote\\]";
        final String replayRegex = "\\[b\\]Reply to \\[pid=\\d+,\\d+,\\d+\\]Reply\\[/pid\\] Post by .+?\\[/b\\]";
        StringBuilder postPrefix = new StringBuilder();
        String content = row.rawContent
                .replaceAll(quoteRegex, "")
                .replaceAll(replayRegex, "");
        final String postTime = row.postDate;
        String mention = null;
        final String name = postInfo.author;
        final String uid = String.valueOf(postInfo.authorId);
        content = FunctionUtils.checkContent(content);
        content = StringUtils.unEscapeHtml(content);
        String tidStr = String.valueOf(param.tid);
        if (postInfo.pid != 0) {
            mention = name;
            postPrefix.append("[quote][pid=")
                    .append(postInfo.pid)
                    .append(',').append(tidStr).append(",").append(param.page)
                    .append("]")// Topic
                    .append("Reply");
            if (postInfo.isAnonymous) {// 是匿名的人
                postPrefix.append("[/pid] [b]Post by [uid=")
                        .append("-1")
                        .append("]")
                        .append(name)
                        .append("[/uid][color=gray](")
                        .append(row.lou)
                        .append("楼)[/color] (");
            } else {
                postPrefix.append("[/pid] [b]Post by [uid=")
                        .append(uid)
                        .append("]")
                        .append(name)
                        .append("[/uid] (");
            }
            postPrefix.append(postTime)
                    .append("):[/b]\n")
                    .append(content)
                    .append("[/quote]\n");
        }

        Intent intent = new Intent();
        if (!StringUtils.isEmpty(mention)) {
            intent.putExtra("mention", mention);
        }
        intent.putExtra("prefix", StringUtils.removeBrTag(postPrefix.toString()));
        intent.putExtra("tid", tidStr);
        intent.putExtra("action", "reply");
        mBaseView.startPostActivity(intent);
    }

    @Override
    public void loadCachePage() {

    }

    @Override
    public void onViewCreated() {
        if (mRequestParam != null && mRequestParam.loadCache) {
            mBaseModel.loadCachePage(mRequestParam, mDataCallBack);
        }
    }

    /**
     * 跨页「回复 / 引用」补不出被引用正文时，先把这一页缺的目标交给反查：
     * 先翻本地缓存，缓存没有就按引用头里那一页取回整页并顺手落库（见 [QuoteBackfill]）。
     *
     * 补到之后重新读库、重算引用块再刷新，那一行 `Reply to …` 就变成带框的引用。
     * 只看某人 / 按 pid 定位 / 搜索片段本来就不落库，读不回来，这里直接跳过。
     */
    private void requestQuoteBackfill(ThreadInfo data) {
        if (data == null || mRequestParam == null || mBaseView == null) {
            return;
        }
        if (mRequestParam.tid == 0 || mRequestParam.pid != 0
                || mRequestParam.authorId != 0 || mRequestParam.searchPost != 0) {
            return;
        }
        if (data.unresolvedQuotes.isEmpty()) {
            return;
        }
        // 值是被引用楼所在的页码，反查按页取整页，才能拿到真实楼号
        Map<Integer, Integer> quotes = new HashMap<>(data.unresolvedQuotes);
        quotes.keySet().removeAll(mQuoteBackfillRequested);
        if (quotes.isEmpty()) {
            return;
        }
        mQuoteBackfillRequested.addAll(quotes.keySet());
        final int tid = mRequestParam.tid;
        final int page = mRequestParam.page;
        QuoteBackfill.backfill(tid, quotes, filled -> {
            if (mBaseView != null && !filled.isEmpty()) {
                applyQuoteBackfill(tid, page);
            }
        });
    }

    /**
     * 反查拿到被引用楼之后刷新这一页。
     *
     * 重新从库里读一遍再补：库里这一页的楼层对象是旧的那份，就地改字段的话
     * DiffUtil 比对的两边是同一批对象，界面不会重绘；读回来是新对象，差异才会被发现。
     */
    private void applyQuoteBackfill(int tid, int page) {
        Maybe.fromCallable(() -> {
                    ThreadInfo reloaded = ArticleBrowseStore.INSTANCE.load(tid, page);
                    if (reloaded == null) {
                        return null;
                    }
                    return ThreadInfoParse.restoreQuotes(reloaded, new HtmlConfigService()) ? reloaded : null;
                })
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(reloaded -> {
                    if (mBaseView == null) {
                        return;
                    }
                    mThreadData = reloaded;
                    mBaseView.setData(reloaded);
                });
    }

    /**
     * 横滑预加载：用户开始滑向这一页时，把本地缓存和网络请求一起发出去。
     *
     * 与 [onResume] 共用 [startLoad]，谁先到谁发、后到的直接跳过，
     * 所以滑到之后不会再重复请求一次。
     */
    public void preload() {
        startLoad(false);
    }

    /**
     * 一页只加载一次：缓存先上屏，网络按缓存新旧决定要不要发。
     * 不调用 [loadPage] 是因为它会开下拉刷新动画，离屏页转着刷新圈没人看，
     * 等滑过去还挂着，观感不对。
     *
     * @param fromResume true 表示这次是「当前显示页」自己触发的（进帖、切页回来）。
     *                   进帖后的第一次只有这种来源能领到配额，见 [ArticleShareViewModel#consumeEnterLoad]。
     */
    private void startLoad(boolean fromResume) {
        if (mRequestParam == null || mRequestParam.loadCache
                || mThreadData != null || mLoadStarted) {
            return;
        }
        mLoadStarted = true;
        // 锁定本次加载所属的账号：进帖时缓存与网络并行，两者共用这一次会话
        beginRequestSession();
        // 从列表点进帖子后的第一次加载：缓存和网络一起走，这一页不受「有缓存就不请求」限制
        boolean enterLoad = fromResume && mBaseView != null && mBaseView.consumeEnterLoad();
        PerfTrace.INSTANCE.mark("load.start", mRequestParam.tid, mRequestParam.page,
                enterLoad ? "enter=true" : "");
        if (enterLoad) {
            mBaseModel.loadCachePageTimed(mRequestParam, cacheCallback(false));
            requestNetwork("enter");
            return;
        }
        mBaseModel.loadCachePageTimed(mRequestParam, cacheCallback(true));
    }

    /**
     * @param requestWhenCached false 时不管缓存新旧，上屏即可（进帖首次，网络已同时在路上）；
     *                          true 时有缓存就不再请求网络，只有完全没缓存的页才走网络。
     */
    private OnHttpCallBack<ArticleBrowseStore.CachedPage> cacheCallback(boolean requestWhenCached) {
        return new OnHttpCallBack<ArticleBrowseStore.CachedPage>() {
            @Override
            public void onError(String text) {
                // 账号已切换就别再发网络请求了，发出去的结果也没人要
                if (isStaleResult()) {
                    return;
                }
                // 这一页没缓存过，直接走网络
                requestNetwork("nocache");
            }

            @Override
            public void onError(String msg, Throwable t) {
                if (isStaleResult()) {
                    return;
                }
                requestNetwork("nocache");
            }

            @Override
            public void onSuccess(ArticleBrowseStore.CachedPage data) {
                if (mBaseView == null || isStaleResult()) {
                    return;
                }
                long age = System.currentTimeMillis() - data.getCachedAt();
                ThreadInfo cached = data.getInfo();
                if (PerfTrace.INSTANCE.enabled()) {
                    PerfTrace.INSTANCE.mark("cache.ok", mRequestParam.tid, mRequestParam.page,
                            "age=" + age + " " + describe(cached));
                    PerfTrace.INSTANCE.markMs("cache.age", age, mRequestParam.tid, mRequestParam.page, "");
                }
                // 网络结果已经先到了，这份缓存是旧的，丢掉，避免把新内容盖回去
                if (mThreadData == null) {
                    ThreadInfo info = cached;
                    // 读库这条路不经过解析：先把库里这一页的引用补一遍，
                    // 补不出来的目标会记到 unresolvedQuotes 上，接着走反查。
                    ThreadInfoParse.restoreQuotes(info, new HtmlConfigService());
                    // setData 必须是这段里最后一个碰 mBaseView 的调用：
                    // 它内部会更新回复数，页数变化时 ViewPager 会重建并销毁当前页，
                    // 随后 detachView() 把 mBaseView 置空，再往后调用就会 NPE。
                    mBaseView.setData(info);
                    requestQuoteBackfill(info);
                }
                if (!requestWhenCached) {
                    return;
                }
                // 本地已经有这一页的内容就不再请求网络。
                // 之前按「一分钟」判断，结果整帖都缓存过、但都超过一分钟，
                // 快速翻页时每页都发请求，几秒内连着十几个，直接把服务端打到限流；
                // 而翻页看到的内容本来就不需要每次刷新，要新内容有下拉刷新和进帖首次。
                PerfTrace.INSTANCE.mark("net.skip", mRequestParam.tid, mRequestParam.page,
                        "age=" + age);
            }
        };
    }

    /** 真正发网络请求；下拉刷新走 [loadPage]，这里只服务进帖首次/预加载 */
    private void requestNetwork(String source) {
        if (mBaseView == null || mRequestParam == null) {
            return;
        }
        PerfTrace.INSTANCE.mark("net.request", mRequestParam.tid, mRequestParam.page, "src=" + source);
        if (mUserCompatMode) {
            mBaseModel.loadPageWithAppApi(mRequestParam, mHeaderMap, mAppApiCallback);
        } else {
            mBaseModel.loadPage(mRequestParam, mHeaderMap, mRetryCallback);
        }
    }

    @Override
    protected void onResume() {
        startLoad(true);
        super.onResume();
    }
}
