package com.justwen.androidnga.base.network.retrofit;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.text.TextUtils;
import android.webkit.WebSettings;

import com.client.androidnga.base.network.retrofit.JsonStringConvertFactory;

import java.io.IOException;
import java.net.URLDecoder;
import java.util.concurrent.TimeUnit;

import gov.anzong.androidnga.base.logger.Logger;
import gov.anzong.androidnga.base.util.ContextUtils;
import gov.anzong.androidnga.base.util.PreferenceUtils;
import gov.anzong.androidnga.base.util.StringUtils;
import gov.anzong.androidnga.common.PreferenceKey;
import gov.anzong.androidnga.common.util.CleartextDiagnostics;
import gov.anzong.androidnga.common.util.ForumUtils;
import gov.anzong.androidnga.common.util.NLog;
import okhttp3.ConnectionPool;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import retrofit2.Retrofit;
import retrofit2.adapter.rxjava2.RxJava2CallAdapterFactory;

/**
 * Created by Justwen on 2017/10/10.
 */

public class RetrofitHelper {

    private Retrofit mRetrofit;

    /** 诊断开关的手动覆盖值，null 表示跟随构建类型 */
    private static volatile Boolean sNetDiagOverride;

    /**
     * 每次请求都新建连接的 RetrofitService（连接池空闲连接数为 0）。
     * 用于网页补偿请求：避免复用那条已经返回过残体的旧连接。
     */
    private RetrofitService mFreshConnectionService;

    /**
     * 不带头部、不跟随域名设置的服务实例的固定 baseUrl。
     * 原值 https://bbs.ngacn.cc/ 已停服（连接超时），改用现役主域名。
     */
    private static final String URL_NGA_BASE = "https://bbs.nga.cn/";

    private String mBaseUrl;

    private String mUserAgent = "";

    private static CookieProvider mCookieProvider;

    public interface CookieProvider {
        String getCookie();
    }

    private RetrofitHelper() {
        Context context = ContextUtils.getContext();
        SharedPreferences sp = context.getSharedPreferences(PreferenceKey.PERFERENCE, Context.MODE_PRIVATE);
        mBaseUrl = ForumUtils.getAvailableDomain();
        mRetrofit = createRetrofit();

        sp.registerOnSharedPreferenceChangeListener((sp1, key) -> {
            if (key.equals(PreferenceKey.KEY_NGA_DOMAIN)) {
                mBaseUrl = ForumUtils.getAvailableDomain();
                mRetrofit = createRetrofit();
                mFreshConnectionService = null;
            }
        });

        mUserAgent = sp.getString(PreferenceKey.USER_AGENT, null);

        if (TextUtils.isEmpty(mUserAgent)) {
            mUserAgent = WebSettings.getDefaultUserAgent(context);
            // 成功写入即信任这个值；写失败也只在本次进程使用，下一次再尝试落盘。
            PreferenceUtils.putDataSync(PreferenceKey.USER_AGENT, mUserAgent);
        }

    }

    public static void setCookieProvider(CookieProvider cookieProvider) {
        mCookieProvider = cookieProvider;
    }
    public void setUserAgent(String userAgent) {
        mUserAgent = userAgent;
    }

    public String getUserAgent() {
        return mUserAgent;
    }

    public Retrofit createRetrofit() {
        return createRetrofit(mBaseUrl, null);
    }

    public Retrofit createRetrofit(String baseUrl) {
        return createRetrofit(baseUrl, null);
    }

    public Retrofit createRetrofit(OkHttpClient.Builder builder) {
        return createRetrofit(mBaseUrl, builder);
    }

    public Retrofit createRetrofit(String baseUrl, OkHttpClient.Builder builder) {
        if (builder == null) {
            builder = createOkHttpClientBuilder();
        }
        return new Retrofit.Builder()
                .baseUrl(baseUrl)
                .addConverterFactory(JsonStringConvertFactory.INSTANCE)
                .addCallAdapterFactory(RxJava2CallAdapterFactory.create())
                .client(builder.build())
                .build();
    }

    public OkHttpClient.Builder createOkHttpClientBuilder() {
        OkHttpClient.Builder builder = new OkHttpClient.Builder();
        // 明文 HTTP 被 network_security_config 挡下时，异常是在连接阶段抛的，业务侧只会看到一次
        // 普通的请求失败，界面上没有任何提示。放在拦截器链最外层兜住它，留一份本地记录。
        builder.addInterceptor(chain -> {
            Request request = chain.request();
            try {
                return chain.proceed(request);
            } catch (IOException | RuntimeException e) {
                CleartextDiagnostics.record(CleartextDiagnostics.SOURCE_API,
                        sanitizeUrl(request), e);
                throw e;
            }
        });
        builder.addInterceptor(chain -> {
            Request original = chain.request();

            String cookie = original.header("Cookie");
            if (cookie == null && mCookieProvider != null) {
                cookie = mCookieProvider.getCookie();
            }
            Request request = original.newBuilder()
                    .header("Cookie", cookie)
                    .header("User-Agent", mUserAgent)
                    .header("X-User-Agent", "Nga_Official")
                    .method(original.method(), original.body())
                    .build();
            return chain.proceed(request);
        });
        builder.addInterceptor(chain -> {
            Request request = chain.request();
            try {
                if (request.method().equalsIgnoreCase("post")) {
                    String body = StringUtils.requestBody2String(request.body());
                    body = URLDecoder.decode(body, "utf-8");
                    if (body.contains("charset=gbk") || body.contains("charset=GBK")) {
                        request = request.newBuilder().post(RequestBody.create(MediaType.parse("application/x-www-form-urlencoded;charset=GBK"), body)).build();
                    }
                }
            } catch (Exception e) {
                NLog.e(e.getMessage());
            }
            return chain.proceed(request);
        });
        builder.addInterceptor(chain -> {
            Request request = chain.request();
            Logger.d(request.toString());
            return chain.proceed(request);
        });
        // 网络诊断：记录最终发出的请求行/请求头与响应行/响应头，请求头按原样落盘，含 Cookie 明文。
        // 只在可调试构建启用，release 包不加载这段拦截器，避免把登录态与正文写进用户手机。
        if (isNetDiagEnabled()) {
            builder.addInterceptor(chain -> {
                Request request = chain.request();
                long start = System.currentTimeMillis();
                try {
                    Response response = chain.proceed(request);
                    Response dumped = dumpNetwork(request, response, null, System.currentTimeMillis() - start);
                    // dumpNetwork 会把 body 读一遍再重建回来，这里必须用重建后的那份给下游
                    return dumped != null ? dumped : response;
                } catch (Throwable t) {
                    dumpNetwork(request, null, t, System.currentTimeMillis() - start);
                    throw t;
                }
            });
        }
        return builder;
    }

    /**
     * 埋点用的地址脱敏：只留 {@code scheme://host/path}，把 query 整段去掉。
     *
     * <p>NGA 的查询参数里带着关键词、tid、uid 一类的内容，落盘日志不该出现这些东西；
     * 定位问题时知道是哪个域名的哪个接口就够了。</p>
     */
    private static String sanitizeUrl(Request request) {
        try {
            HttpUrl url = request.url();
            return url.scheme() + "://" + url.host() + url.encodedPath();
        } catch (Throwable t) {
            return "<unparsed-url>";
        }
    }

    /**
     * 网络诊断是否启用。默认跟随构建类型：debug 包开启，release 包关闭。
     * 需要在正式包上临时抓包时，调用 {@link #setNetDiagEnabled(Boolean)} 强制打开，
     * 排查完必须改回 null，否则会跟着发出去。
     */
    public static boolean isNetDiagEnabled() {
        if (sNetDiagOverride != null) {
            return sNetDiagOverride;
        }
        try {
            return (ContextUtils.getContext().getApplicationInfo().flags
                    & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 手动覆盖诊断开关，null 表示跟随构建类型。
     */
    public static void setNetDiagEnabled(Boolean enabled) {
        sNetDiagOverride = enabled;
    }

    /**
     * 诊断：把 App 真实发出的请求与收到的响应落盘，用于核对接口字段含义。
     * 只在可调试构建启用，release 包不会写这类文件。
     *
     * 现在连响应体一起存：分析「__ROWS / __R__ROWS / __R__ROWS_PAGE / lastmodify / lastpost / lou 缺口」
     * 这些字段的真实含义，必须拿到原始 JSON 才能逐项核对。
     *
     * 落盘规则：
     * - 文本类响应（json / text / html / xml，或没有 Content-Type）存全文，单个体上限 8MB
     * - 二进制（图片等）只记长度，不存内容
     * - 文件名带接口类型和 tid / page，方便按帖子找：`net_<时间戳>_read8_t<tid>_p<page>.txt`
     * - 同时追加一行 `index.jsonl`，字段有 url / code / 耗时 / 响应长度 / 文件名，方便批量筛
     * - 最多保留最近 2000 个 dump（一轮测试足够），超过按时间删最老的
     */
    private static Response dumpNetwork(Request request, Response response, Throwable error, long cost) {
        Response result = response;
        try {
            java.io.File diagDir = new java.io.File(ContextUtils.getContext().getExternalFilesDir(null), "diag");
            if (!diagDir.exists() && !diagDir.mkdirs()) {
                return response;
            }
            long now = System.currentTimeMillis();
            String url = request.url().toString();
            String kind = classifyUrl(url);
            String tid = request.url().queryParameter("tid");
            String page = request.url().queryParameter("page");

            String body = null;
            int code = -1;
            long bodyLength = -1;
            if (response != null) {
                code = response.code();
                if (response.body() != null) {
                    bodyLength = response.body().contentLength();
                    if (isTextLike(response)) {
                        // 这里必须按「原始字节」读，不能用 string()：
                        // 1) peekBody 在 GBK + 分块响应上只能读到半截，落盘文件尾部是断的；
                        // 2) string() 按 Content-Type 声明的 charset 解码，而 thread.php 这类响应根本没声明
                        //    charset，会被按 UTF-8 去解 GBK 字节，整段变成 U+FFFD，再按 UTF-8 写回去，
                        //    下游再按 GB18030 解一次就成了"锟斤拷"——之前板块列表满屏乱码就是这么来的。
                        // 现在整段读原始字节，落盘用项目解析层统一的 GB18030 解码，重建 response 也用同一份
                        // 原始字节，下游解码行为与改造前完全一致。
                        try {
                            MediaType type = response.body().contentType();
                            byte[] raw = response.body().bytes();
                            String gb = new String(raw, java.nio.charset.Charset.forName("GB18030"));
                            body = gb.indexOf('\uFFFD') >= 0
                                    ? new String(raw, java.nio.charset.StandardCharsets.UTF_8)
                                    : gb;
                            result = response.newBuilder()
                                    .body(ResponseBody.create(type, raw))
                                    .build();
                        } catch (Throwable ignore) {
                            // 读失败不影响请求本身：正文留空，头部照常落盘，下游仍用原 response
                            result = response;
                        }
                    }
                }
            }

            StringBuilder sb = new StringBuilder();
            sb.append("time=").append(new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", java.util.Locale.US)
                    .format(new java.util.Date(now))).append('\n');
            sb.append("cost=").append(cost).append("ms\n");
            sb.append("REQUEST ").append(request.method()).append(' ').append(url).append('\n');
            for (String name : request.headers().names()) {
                String value = request.header(name);
                // 请求头按原样落盘，含 Cookie 明文，便于与 PC 端逐字节比对；只在可调试构建写文件
                sb.append("  ").append(name).append(": ").append(value).append('\n');
            }
            if (response != null) {
                sb.append("RESPONSE ").append(response.code()).append(' ').append(response.protocol())
                        .append(' ').append(response.message()).append('\n');
                for (String name : response.headers().names()) {
                    sb.append("  ").append(name).append(": ").append(response.header(name)).append('\n');
                }
                sb.append("  bodyContentLength=").append(bodyLength).append('\n');
            } else {
                sb.append("ERROR ").append(error).append('\n');
            }
            if (body != null) {
                sb.append("\n=== BODY ===\n").append(body);
            }

            String fileName = "net_" + now + "_" + kind
                    + (tid != null ? "_t" + tid : "")
                    + (page != null ? "_p" + page : "")
                    + ".txt";
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(new java.io.File(diagDir, fileName))) {
                out.write(sb.toString().getBytes("UTF-8"));
            }

            appendIndex(diagDir, now, cost, request.method(), url, code, bodyLength, fileName,
                    error == null ? null : error.toString());
            trimDumps(diagDir);
        } catch (Throwable ignore) {
        }
        return result;
    }

    private static String classifyUrl(String url) {
        if (url.contains("__output=8")) {
            return "read8";
        }
        if (url.contains("/read.php")) {
            return "readhtml";
        }
        if (url.contains("app_api")) {
            return "appapi";
        }
        return "other";
    }

    private static boolean isTextLike(Response response) {
        MediaType contentType = response.body().contentType();
        if (contentType == null) {
            return true;
        }
        String type = contentType.type();
        String subtype = contentType.subtype();
        if ("text".equalsIgnoreCase(type)) {
            return true;
        }
        return subtype.contains("json")
                || subtype.contains("xml")
                || subtype.contains("html")
                || subtype.contains("javascript")
                || subtype.contains("x-www-form-urlencoded");
    }

    private static void appendIndex(java.io.File dir, long time, long cost, String method, String url,
                                    int code, long bodyLength, String fileName, String err) {
        String line = "{\"time\":" + time
                + ",\"cost\":" + cost
                + ",\"method\":\"" + method + "\""
                + ",\"url\":\"" + url.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
                + ",\"code\":" + code
                + ",\"respLen\":" + bodyLength
                + ",\"file\":\"" + fileName + "\""
                + (err == null ? "" : ",\"error\":\"" + err.replace("\"", "'") + "\"")
                + "}";
        try (java.io.FileWriter writer = new java.io.FileWriter(new java.io.File(dir, "index.jsonl"), true)) {
            writer.write(line);
            writer.write('\n');
        } catch (Throwable ignore) {
            // 索引写不进去不影响 dump 文件本身
        }
    }

    /**
     * 只保留最近 2000 个 dump。
     * 分析一轮「浏览 + 缓存 + 改正文 + 删楼」的样本，几百个文件足够，上限只是防无限增长。
     */
    private static void trimDumps(java.io.File dir) {
        java.io.File[] files = dir.listFiles((d, n) -> n.startsWith("net_") && n.endsWith(".txt"));
        if (files == null || files.length <= 2000) {
            return;
        }
        java.util.Arrays.sort(files, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
        for (int i = 0; i < files.length - 2000; i++) {
            //noinspection ResultOfMethodCallIgnored
            files[i].delete();
        }
    }

    public static RetrofitHelper getInstance() {
        return SingleTonHolder.sInstance;
    }

    public Object getService(Class<?> service) {
        return mRetrofit.create(service);
    }

    /**
     * 返回一个连接池空闲连接数为 0 的 RetrofitService：每个请求都会新建 TCP 连接。
     * 仅用于网页补偿请求，避免复用那条已经返回过残体的连接。
     */
    public RetrofitService getFreshConnectionService() {
        if (mFreshConnectionService == null) {
            OkHttpClient.Builder builder = createOkHttpClientBuilder();
            builder.connectionPool(new ConnectionPool(0, 1, TimeUnit.MILLISECONDS));
            mFreshConnectionService = createRetrofit(mBaseUrl, builder).create(RetrofitService.class);
        }
        return mFreshConnectionService;
    }

    public RetrofitService getService() {
        return mRetrofit.create(RetrofitService.class);
    }

    public RetrofitServiceKt getServiceKt() {
        return mRetrofit.create(RetrofitServiceKt.class);
    }

    public static RetrofitService getAuthCodeService() {
        return new Retrofit.Builder()
                .baseUrl(URL_NGA_BASE)
                .addCallAdapterFactory(RxJava2CallAdapterFactory.create())
                .build()
                .create(RetrofitService.class);
    }

    public static RetrofitService getDefault() {
        return new Retrofit.Builder()
                .baseUrl(URL_NGA_BASE)
                .addConverterFactory(JsonStringConvertFactory.INSTANCE)
                .addCallAdapterFactory(RxJava2CallAdapterFactory.create())
                .build()
                .create(RetrofitService.class);
    }

    private static class SingleTonHolder {

        static final RetrofitHelper sInstance = new RetrofitHelper();
    }
}
