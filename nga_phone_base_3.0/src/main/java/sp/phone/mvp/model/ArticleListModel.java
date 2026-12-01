package sp.phone.mvp.model;

import com.client.androidnga.core.parse.ForumParsekUtils;
import com.client.androidnga.core.parse.ThreadInfoAppParse;
import com.client.androidnga.core.parse.ThreadInfoHtmlParse;
import com.client.androidnga.core.parse.ThreadInfoParse;
import com.trello.rxlifecycle3.android.FragmentEvent;

import org.apache.commons.io.FileUtils;

import java.io.File;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.alibaba.fastjson2.JSON;
import gov.anzong.androidnga.base.util.ContextUtils;
import gov.anzong.androidnga.db.cache.ArticleBrowseStore;
import gov.anzong.androidnga.db.cache.PerfTrace;
import gov.anzong.androidnga.http.OnHttpCallBack;
import gov.anzong.androidnga.service.HtmlConfigService;
import io.reactivex.Observable;
import io.reactivex.ObservableOnSubscribe;
import io.reactivex.android.schedulers.AndroidSchedulers;
import io.reactivex.annotations.NonNull;
import io.reactivex.functions.Function;
import io.reactivex.schedulers.Schedulers;

import com.client.androidnga.core.data.model.ThreadInfo;
import com.client.androidnga.core.data.model.ThreadPostInfo;
import com.justwen.androidnga.base.network.retrofit.RetrofitHelper;
import com.justwen.androidnga.base.network.retrofit.RetrofitService;
import sp.phone.mvp.contract.ArticleListContract;
import sp.phone.mvp.model.convert.ErrorConvertFactory;
import sp.phone.param.ArticleListParam;
import sp.phone.rxjava.BaseSubscriber;
import gov.anzong.androidnga.common.util.NLog;
import gov.anzong.androidnga.account.AccountDataScope;

/**
 * 加载帖子内容
 * Created by Justwen on 2017/7/10.
 */

public class ArticleListModel extends BaseModel implements ArticleListContract.Model {

    private static final String TAG = ArticleListModel.class.getSimpleName();

    /**
     * 这次请求发起时所属的账号。
     *
     * 写库用的是"当前账号"，不是"发起时的账号"。异步请求在路上时用户切了号，
     * 回来这份数据就会被写进新账号的缓存库，而且是持久污染——刷新页面也不会自己好。
     * 所以落库前必须再比一次。
     */
    private String mRequestUid = "";

    /** 这份数据还是不是发起时那个账号 */
    private boolean isSameAccountAsRequest() {
        return mRequestUid.equals(AccountDataScope.INSTANCE.currentUid());
    }

    /**
     * 首次请求：__output=8 的 JSON 直出（原生数据，最快）。
     */
    private static final int ATTEMPT_JSON = 0;

    /**
     * 补救请求：JSON 直出被服务端截断时，改取网页（HTML），把网页数据还原成原生数据后再渲染。
     * 不做重试（截断是服务端行为，重试只会重复拿到同一段残体），也不做截断补齐（会漏数据）。
     */
    private static final int ATTEMPT_HTML = 1;

    private static final String HEADER_CONNECTION = "Connection";

    private static final String HEADER_CACHE_CONTROL = "Cache-Control";

    private static final String HEADER_PRAGMA = "Pragma";

    private RetrofitService mService;

    public ArticleListModel() {
        mService = (RetrofitService) RetrofitHelper.getInstance().getService(RetrofitService.class);
    }

    public String getUrl(ArticleListParam param) {
        StringBuilder url = new StringBuilder(getAvailableDomain()).append("/read.php?");
        appendTopicSelectors(url, param);
        url.append("&page=").append(param.page)
                .append("&__output=8&noprefix&v2");
        return url.toString();
    }

    /**
     * tid / pid / authorid 必须排在 page 前面。
     *
     * 实测：带 authorid 时，如果 page 写在 tid/authorid 前面，服务端会忽略 page，
     * 每次都返回作者的第 1 页（page=2、page=3 拿到的楼完全一样）；把选择条件放前面才正常翻页。
     */
    private void appendTopicSelectors(StringBuilder url, ArticleListParam param) {
        if (param.tid != 0) {
            url.append("tid=").append(param.tid).append('&');
        }
        if (param.pid != 0) {
            url.append("pid=").append(param.pid).append('&');
        }
        if (param.authorId != 0) {
            url.append("authorid=").append(param.authorId).append('&');
        }
    }

    @Override
    public void loadPage(ArticleListParam param, final OnHttpCallBack<ThreadInfo> callBack) {
        loadPage(param, null, callBack);
    }

    public void loadPageWithAppApi(ArticleListParam param, Map<String, String> header, OnHttpCallBack<ThreadInfo> callBack) {
        mRequestUid = AccountDataScope.INSTANCE.currentUid();
        String appApiUrl = getAvailableDomain() + "/app_api.php?__lib=post&__act=list";
        Map<String, String> appApiFields = new HashMap<>();
        appApiFields.put("page", String.valueOf(param.page));
        if (param.tid != 0) {
            appApiFields.put("tid", String.valueOf(param.tid));
        }
        if (param.pid != 0) {
            appApiFields.put("pid", String.valueOf(param.pid));
        }
        if (param.authorId != 0) {
            appApiFields.put("authorid", String.valueOf(param.authorId));
        }
        mService.post(appApiUrl, header, appApiFields).subscribeOn(Schedulers.io())
                .observeOn(Schedulers.io())
                .compose(getLifecycleProvider().bindUntilEvent(FragmentEvent.DETACH))
                .map(s -> {
                    ThreadInfo data = ThreadInfoAppParse.parse(s, new HtmlConfigService());;
                    if (data == null) {
                        throw new ServerException("NGA后台抽风了，请尝试右上角菜单中的使用内置浏览器打开");
                    } else {
                        return persistAndReload(param, data);
                    }
                })
                .observeOn(AndroidSchedulers.mainThread())
                .compose(getLifecycleProvider().bindUntilEvent(FragmentEvent.DETACH))
                .subscribe(new BaseSubscriber<>() {

                    @Override
                    public void onNext(@NonNull ThreadInfo threadData) {
                        callBack.onSuccess(threadData);
                    }

                    @Override
                    public void onError(@NonNull Throwable throwable) {
                        throwable.printStackTrace();
                        callBack.onError(throwable.getMessage(), throwable);
                    }
                });
    }

    @Override
    public void loadPage(ArticleListParam param, Map<String, String> header, OnHttpCallBack<ThreadInfo> callBack) {
        mRequestUid = AccountDataScope.INSTANCE.currentUid();
        // 只看某人 / 只看楼主的独立页面完全走网络，不读缓存库
        loadPageInternal(param, header, callBack, ATTEMPT_JSON);
    }

    /**
     * 网页解析的地址：与 JSON 直出同一个 read.php，只是不再要 __output=8（那是 JSON 直出的开关）。
     */
    public String getHtmlUrl(ArticleListParam param) {
        StringBuilder url = new StringBuilder(getAvailableDomain()).append("/read.php?");
        appendTopicSelectors(url, param);
        url.append("page=").append(param.page);
        return url.toString();
    }

    private void loadPageInternal(final ArticleListParam param, final Map<String, String> header,
                                  final OnHttpCallBack<ThreadInfo> callBack, final int attempt) {
        final boolean viaHtml = attempt == ATTEMPT_HTML;
        PerfTrace.INSTANCE.mark("net.attempt", param.tid, param.page,
                "mode=" + (viaHtml ? "html" : "json") + " pid=" + param.pid);
        final String url = viaHtml ? getHtmlUrl(param) : getUrl(param);
        final Map<String, String> requestHeader = buildRequestHeader(header, attempt);
        RetrofitService service = viaHtml
                ? RetrofitHelper.getInstance().getFreshConnectionService()
                : mService;
        service.get(url, requestHeader)
                .subscribeOn(Schedulers.io())
                // 解析要跑在后台，但用现成的 io 线程池即可：
                // newThread() 每次调用都会新建一条裸线程，进帖一次就多一条无复用的线程，
                // 解析本身只有几十毫秒，不值得为它付线程创建与销毁的代价。
                .observeOn(Schedulers.io())
                .compose(getLifecycleProvider().<String>bindUntilEvent(FragmentEvent.DETACH))
                .map(new Function<String, ThreadInfo>() {
                    @Override
                    public ThreadInfo apply(@NonNull String s) throws Exception {
                        long time = System.currentTimeMillis();
                        ThreadInfo data = null;
                        try {
                            data = viaHtml
                                    ? ThreadInfoHtmlParse.parse(s, new HtmlConfigService(), param.page, param.tid)
                                    : ThreadInfoParse.parse(s, new HtmlConfigService());
                        } catch (Throwable t) {
                            writeDiag(diagName(viaHtml ? "html_fail" : "fail", param.tid, attempt), url, s, t);
                        }
                        NLog.e(TAG, (viaHtml ? "html " : "json ") + "time = " + (System.currentTimeMillis() - time));
                        if (data == null) {
                            writeDiag(diagName(viaHtml ? "html_empty" : "empty", param.tid, attempt), url, s, null);
                            // JSON 直出可能带着服务端的错误提示（如帖子被删），这种不是截断，不走网页解析
                            String errorMsg = viaHtml ? null : ForumParsekUtils.parseErrorMsg(s);
                            if (errorMsg != null) {
                                throw new Exception(errorMsg);
                            }
                            throw new ServerException("NGA后台抽风了，请尝试右上角菜单中的使用内置浏览器打开");
                        }
                        writeDiag(diagName(viaHtml ? "html_ok" : "ok", param.tid, attempt), url, s, null);
                        if (PerfTrace.INSTANCE.enabled()) {
                            PerfTrace.INSTANCE.mark("parse.ok", param.tid, param.page,
                                    "mode=" + (viaHtml ? "html" : "json") + " " + describe(data));
                        }
                        return persistAndReload(param, data);
                    }
                })
                .observeOn(AndroidSchedulers.mainThread())
                .compose(getLifecycleProvider().<ThreadInfo>bindUntilEvent(FragmentEvent.DETACH))
                .subscribe(new BaseSubscriber<ThreadInfo>() {

                    @Override
                    public void onNext(@NonNull ThreadInfo threadData) {
                        callBack.onSuccess(threadData);
                    }

                    @Override
                    public void onError(@NonNull Throwable throwable) {
                        // 服务端 __output=8 JSON 直出会间歇性截断，且同一时刻网页是完整的：
                        // 不重试（重试只会拿到同一段残体）、不补齐（会丢数据），直接改走网页解析。
                        if (!viaHtml && throwable instanceof ServerException) {
                            writeDiag("html_" + param.tid + "_trigger", url, "switch to html", throwable);
                            loadPageInternal(param, header, callBack, ATTEMPT_HTML);
                            return;
                        }
                        callBack.onError(ErrorConvertFactory.getErrorMessage(throwable), throwable);
                    }
                });
    }

    private String diagName(String kind, int tid, int attempt) {
        return kind + "_" + tid + (attempt == 0 ? "" : "_a" + attempt);
    }

    /**
     * 「网络 → 库 → 界面」，都不拿网络数据顶替库里的那份：
     *
     * - 正常整页浏览：page 是整帖第 N 页，写进 cache_page 后从库里读回。
     * - 只看某人 / 只看楼主：独立页面、完全走网络，不写库、不从库里读。
     * - 按 pid 定位、搜索结果仍是片段，不入库。
     *
     * 写库失败、读不回来都当错误抛出去，不能让界面悄悄用另一份数据。
     */
    private ThreadInfo persistAndReload(ArticleListParam param, ThreadInfo data) {
        if (data == null) {
            return null;
        }
        if (PerfTrace.INSTANCE.enabled()) {
            PerfTrace.INSTANCE.mark("persist.enter", param.tid, param.page,
                    "pid=" + param.pid + " " + describe(data));
        }
        // 账号在请求路上被切走：这份数据属于上一个账号，写进当前账号的库就是持久污染。
        // 不写库，原样返给上层；上层（Presenter）同样会按账号比对，不显示它。
        if (!isSameAccountAsRequest()) {
            NLog.e(TAG, "skip persist: account changed during request");
            PerfTrace.INSTANCE.mark("persist.skip", param.tid, param.page, "reason=account");
            return data;
        }
        if (param.tid == 0 || param.page <= 0 || data.pageInfo == null) {
            PerfTrace.INSTANCE.mark("persist.skip", param.tid, param.page,
                    "reason=param tid=" + param.tid + " page=" + param.page);
            return data;
        }
        if (param.authorId != 0 || param.pid != 0 || param.searchPost != 0) {
            PerfTrace.INSTANCE.mark("persist.skip", param.tid, param.page,
                    "reason=scope authorid=" + param.authorId + " pid=" + param.pid
                            + " search=" + param.searchPost);
            return data;
        }
        try {
            ArticleBrowseStore.PersistOutcome outcome =
                    ArticleBrowseStore.INSTANCE.persistWithOutcome(param, data);
            PerfTrace.INSTANCE.mark("persist.done", param.tid, param.page, "outcome=" + outcome);
            if (outcome == ArticleBrowseStore.PersistOutcome.SKIPPED) {
                throw new IllegalStateException("页面写入本地库失败");
            }
            // 这一页此前库里没有（首次进这帖 / 首次翻到这页）：刚写进去的就是库里唯一那份，
            // 读回来只是把它再还原一遍——3 次查询 + 20 楼重建 + 楼中楼/附件 JSON 反序列化，全都可以省掉。
            // 渲染字段与读回完全一致（首次写入没有旧行可合并，不产生 previousHtml 等标注字段；
            // contentHash / verifiedAt 只用于云端比对，界面不读）。
            // 唯一要守的前提是楼层顺序：界面按 lou 升序排版，服务端顺序不对时仍走读库（库里按 lou 排序）。
            if (outcome == ArticleBrowseStore.PersistOutcome.INSERTED
                    && isSortedByLou(data.postInfoList)) {
                PerfTrace.INSTANCE.mark("persist.reload", param.tid, param.page, "skipped=inserted");
                return data;
            }
            ThreadInfo reloaded = ArticleBrowseStore.INSTANCE.load(param.tid, param.page);
            if (reloaded == null) {
                PerfTrace.INSTANCE.mark("persist.reload", param.tid, param.page, "null");
                throw new IllegalStateException("页面已入库，但读取失败");
            }
            if (PerfTrace.INSTANCE.enabled()) {
                PerfTrace.INSTANCE.mark("persist.reload", param.tid, param.page, describe(reloaded));
            }
            return reloaded;
        } catch (IllegalStateException e) {
            throw e;
        } catch (Throwable t) {
            NLog.e(TAG, "persist page failed: " + t.getMessage());
            throw new IllegalStateException("页面写入本地库失败");
        }
    }

    /** 排查用：把一页里和附件相关的关键形态压成一行（host / 0 楼 HTML 长度 / 附件数 / 原文长度） */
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

    /**
     * 楼层是否已经按 lou 升序排列。界面按这个顺序排版，顺序不对时不能拿内存数据顶替读库结果。
     */
    private static boolean isSortedByLou(List<ThreadPostInfo> posts) {
        if (posts == null) {
            return false;
        }
        int last = Integer.MIN_VALUE;
        for (ThreadPostInfo post : posts) {
            if (post == null || post.lou < last) {
                return false;
            }
            last = post.lou;
        }
        return true;
    }

    /**
     * 按尝试序号构造请求头：网页补救请求强制新建连接并禁用缓存，避免复用那条已返回残体的连接。
     */
    private Map<String, String> buildRequestHeader(Map<String, String> baseHeader, int attempt) {
        Map<String, String> header = new HashMap<>();
        if (baseHeader != null) {
            header.putAll(baseHeader);
        }
        if (attempt > 0) {
            header.put(HEADER_CONNECTION, "close");
            header.put(HEADER_CACHE_CONTROL, "no-cache, no-store");
            header.put(HEADER_PRAGMA, "no-cache");
        }
        return header;
    }

    /**
     * 批量缓存专用：不绑 Fragment 生命周期，解析与回调都在后台线程完成。
     *
     * 前台的 [loadPageInternal] 会在页面 DETACH 时中断，而整帖缓存要跨页连续跑几十分钟，
     * 用户切走页面、锁屏都不能断，所以单独走这条链路。
     */
    public void fetchPageForCache(final ArticleListParam param, final OnHttpCallBack<ThreadInfo> callBack) {
        fetchPageForCacheInternal(param, callBack, ATTEMPT_JSON);
    }

    private void fetchPageForCacheInternal(final ArticleListParam param, final OnHttpCallBack<ThreadInfo> callBack,
                                           final int attempt) {
        final boolean viaHtml = attempt == ATTEMPT_HTML;
        final String url = viaHtml ? getHtmlUrl(param) : getUrl(param);
        final Map<String, String> requestHeader = buildRequestHeader(null, attempt);
        RetrofitService service = viaHtml
                ? RetrofitHelper.getInstance().getFreshConnectionService()
                : mService;
        service.get(url, requestHeader)
                .subscribeOn(Schedulers.io())
                .observeOn(Schedulers.io())
                .map(new Function<String, ThreadInfo>() {
                    @Override
                    public ThreadInfo apply(@NonNull String s) throws Exception {
                        ThreadInfo data = null;
                        try {
                            data = viaHtml
                                    ? ThreadInfoHtmlParse.parse(s, new HtmlConfigService(), param.page, param.tid)
                                    : ThreadInfoParse.parse(s, new HtmlConfigService());
                        } catch (Throwable t) {
                            // 截断的 JSON 会让解析器直接抛异常（fastjson: invalid escape character EOI），
                            // 这里必须转成 ServerException，否则下面的「改走网页」兜底会被整个跳过。
                            writeDiag(diagName(viaHtml ? "html_fail" : "fail", param.tid, attempt), url, s, t);
                        }
                        if (data == null) {
                            writeDiag(diagName(viaHtml ? "html_empty" : "empty", param.tid, attempt), url, s, null);
                            if (viaHtml) {
                                throw new ServerException("网页数据解析失败");
                            }
                            String errorMsg = ForumParsekUtils.parseErrorMsg(s);
                            throw new ServerException(errorMsg != null ? errorMsg : "数据解析失败，请稍后重试");
                        }
                        writeDiag(diagName(viaHtml ? "html_ok" : "ok", param.tid, attempt), url, s, null);
                        return data;
                    }
                })
                .subscribe(new io.reactivex.functions.Consumer<ThreadInfo>() {
                    @Override
                    public void accept(ThreadInfo data) {
                        callBack.onSuccess(data);
                    }
                }, new io.reactivex.functions.Consumer<Throwable>() {
                    @Override
                    public void accept(Throwable t) {
                        // 解析失败（响应被截断、字段缺失等）统一转成 ServerException 改走网页，
                        // 和前台加载同一套兜底
                        if (!viaHtml && t instanceof ServerException) {
                            fetchPageForCacheInternal(param, callBack, ATTEMPT_HTML);
                        } else {
                            // 文案统一走归一化：断网时 UnknownHostException.getMessage() 是英文原文，
                            // 直接上屏会变成 “Unable to resolve host ...”
                            callBack.onError(ErrorConvertFactory.getErrorMessage(t), t);
                        }
                    }
                });
    }

    @Override
    public void loadCachePage(ArticleListParam param, OnHttpCallBack<ThreadInfo> callBack) {
        loadCachePageTimed(param, new OnHttpCallBack<ArticleBrowseStore.CachedPage>() {
            @Override
            public void onError(String text) {
                callBack.onError(text);
            }

            @Override
            public void onError(String msg, Throwable t) {
                callBack.onError(msg, t);
            }

            @Override
            public void onSuccess(ArticleBrowseStore.CachedPage data) {
                callBack.onSuccess(data.getInfo());
            }
        });
    }

    /**
     * 读缓存的带时间版本：上层要知道这一页是多久以前写进库的，
     * 决定还要不要为同一页再打一次网络（见 ArticleListPresenter#startLoad）。
     */
    public void loadCachePageTimed(ArticleListParam param, OnHttpCallBack<ArticleBrowseStore.CachedPage> callBack) {
        Observable.create((ObservableOnSubscribe<ArticleBrowseStore.CachedPage>) emitter -> {
            ArticleBrowseStore.CachedPage page =
                    ArticleBrowseStore.INSTANCE.loadWithTime(param.tid, param.page);
            if (page == null) {
                emitter.onError(new Exception("page not cached"));
                emitter.onComplete();
                return;
            }
            emitter.onNext(page);
            emitter.onComplete();
        }).subscribeOn(Schedulers.io()).observeOn(AndroidSchedulers.mainThread())
                .subscribe(new BaseSubscriber<ArticleBrowseStore.CachedPage>() {
                    @Override
                    public void onNext(ArticleBrowseStore.CachedPage page) {
                        callBack.onSuccess(page);
                    }

                    @Override
                    public void onError(Throwable throwable) {
                        callBack.onError("读取缓存失败！");
                    }
                });
    }

    /**
     * 诊断：把服务端返回原文与解析异常落盘，便于分析"为什么走 WebView 兜底"。
     * 数据写在应用外部目录 diag/ 下，可直接用 adb 读取；只保留最近 50 个 dump 文件。
     * 只在可调试构建启用，release 包不写这类文件。
     */
    private void writeDiag(String name, String url, String body, Throwable t) {
        if (!RetrofitHelper.isNetDiagEnabled()) {
            return;
        }
        try {
            File diagDir = new File(ContextUtils.getContext().getExternalFilesDir(null), "diag");
            if (!diagDir.exists() && !diagDir.mkdirs()) {
                return;
            }
            long now = System.currentTimeMillis();
            StringBuilder sb = new StringBuilder();
            sb.append("time=").append(new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(new java.util.Date(now))).append('\n');
            sb.append("url=").append(url).append('\n');
            sb.append("len=").append(body == null ? -1 : body.length()).append('\n');
            if (t != null) {
                sb.append("ERR=").append(android.util.Log.getStackTraceString(t)).append('\n');
            }
            sb.append(body == null ? "null" : body);
            FileUtils.write(new File(diagDir, name + "_" + now + ".txt"), sb.toString());

            // 追加一行汇总，便于快速筛选是"截断"还是"服务端报错"
            String summary = new java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.US).format(new java.util.Date(now))
                    + " " + name + " len=" + (body == null ? -1 : body.length())
                    + (t == null ? " OK" : " ERR " + t.getClass().getSimpleName() + ": " + t.getMessage())
                    + '\n';
            try (java.io.FileWriter writer = new java.io.FileWriter(new File(diagDir, "summary.log"), true)) {
                writer.write(summary);
            }

            File[] files = diagDir.listFiles((dir, n) -> n.endsWith(".txt"));
            if (files != null && files.length > 50) {
                java.util.Arrays.sort(files, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
                for (int i = 0; i < files.length - 50; i++) {
                    //noinspection ResultOfMethodCallIgnored
                    files[i].delete();
                }
            }
        } catch (Throwable ignore) {
        }
    }

    public static class ServerException extends Exception {

        public ServerException(String message) {
            super(message);
        }
    }

}
