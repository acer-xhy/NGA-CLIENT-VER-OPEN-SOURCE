package gov.anzong.androidnga.common.util;

import android.content.Context;
import android.net.Uri;
import android.security.NetworkSecurityPolicy;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import gov.anzong.androidnga.base.util.ContextUtils;

/**
 * 明文 HTTP 被 {@code network_security_config} 拦下时的本地留痕。
 *
 * <p>Android 对没有进白名单的 {@code http://} 请求是在系统网络层直接拒绝的，三条路径的异常各不相同：
 * OkHttp 抛 {@code UnknownServiceException: CLEARTEXT communication to <host> not permitted by
 * network security policy}；Glide 走的是 {@code HttpURLConnection}，抛的是同义的
 * {@code IOException}；WebView 自己报 {@code net::ERR_CLEARTEXT_NOT_PERMITTED}。三者对用户的表现
 * 完全一样——图片空白、接口静默失败、页面白屏，界面上没有任何提示，出问题时无从下手。</p>
 *
 * <p>这里把命中情况追加到一个本地文件，只记时间、来源、URL 和异常摘要，<b>不记 Cookie、请求体和
 * 响应体</b>，所以可以在正式包里长期开启。</p>
 *
 * <p>记录按 URL 去重：同一个地址反复失败（列表滚动时很常见）只落一条，避免把日志刷爆。</p>
 */
public final class CleartextDiagnostics {

    /** 落盘来源，用于区分是哪条链路被拦的。 */
    public static final String SOURCE_API = "API";
    public static final String SOURCE_IMAGE = "IMAGE";
    public static final String SOURCE_WEBVIEW = "WEBVIEW";

    private static final String LOG_DIR = "diag";
    private static final String LOG_NAME = "cleartext_blocked.log";

    /** 单文件上限，超过后保留后半段，防止无限增长。 */
    private static final long MAX_BYTES = 256 * 1024L;

    /** URL 去重表，容量满了就清空重来，够用且不用管淘汰策略。 */
    private static final int MAX_DEDUP = 256;

    private static final Map<String, Boolean> sReported =
            Collections.synchronizedMap(new LinkedHashMap<String, Boolean>());

    private static final ExecutorService sExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "cleartext-diag");
        thread.setDaemon(true);
        return thread;
    });

    private CleartextDiagnostics() {
    }

    /**
     * 判断异常链上是否有"明文被拦"的痕迹。命中就认为是被 network_security_config 挡下的。
     */
    public static boolean isCleartextBlocked(Throwable throwable) {
        Throwable current = throwable;
        // 防御异常 cause 成环，限制遍历深度
        for (int depth = 0; current != null && depth < 16; depth++) {
            if (isCleartextBlocked(current.getMessage())) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    /**
     * WebView 的 {@code WebResourceError.getDescription()} 走的也是这条判断。
     */
    public static boolean isCleartextBlocked(String message) {
        return message != null
                && !message.isEmpty()
                && message.toLowerCase(Locale.ROOT).contains("cleartext");
    }

    /**
     * 直接问系统策略：这个地址是不是"当前配置下的明文请求，且主机没被放行"。
     *
     * <p>比猜异常文本可靠得多——Glide 会把底层的 {@code IOException: Cleartext HTTP traffic to ...}
     * 重新包装成 {@code HttpException: Failed to connect or obtain data, status code: -1}，
     * 原始信息在 {@code RequestListener} 拿不到。而 {@code NetworkSecurityPolicy} 就是拦截时
     * 实际使用的判定依据，问它不会错判。</p>
     *
     * <p>不会误报：host 不在白名单里的 {@code http://} 请求一定会在发出前被拦，任何失败都归因于它。</p>
     */
    public static boolean isBlockedByPolicy(String url) {
        if (url == null || url.isEmpty()) {
            return false;
        }
        try {
            Uri uri = Uri.parse(url);
            if (!"http".equalsIgnoreCase(uri.getScheme())) {
                return false;
            }
            String host = uri.getHost();
            if (host == null || host.isEmpty()) {
                return false;
            }
            return !NetworkSecurityPolicy.getInstance().isCleartextTrafficPermitted(host);
        } catch (Throwable t) {
            // URI 解析失败或策略查询异常，一律当作"无法判定"，不记
            return false;
        }
    }

    /**
     * 命中就落一条记录；没命中什么都不做，调用方不需要自己判断。
     *
     * <p>判定顺序：异常链里带明文关键字就算命中；否则再看 URL 本身是否落在系统策略的门外。</p>
     *
     * @param source 来源，取 {@link #SOURCE_API} / {@link #SOURCE_IMAGE} / {@link #SOURCE_WEBVIEW}
     * @param url    被拦的地址
     * @param error  失败原因，可以是 {@link Throwable}，也可以直接是异常/错误描述文本
     */
    public static void record(String source, String url, Object error) {
        String reason;
        if (error instanceof Throwable) {
            Throwable throwable = (Throwable) error;
            if (isCleartextBlocked(throwable)) {
                reason = describe(throwable);
            } else if (isBlockedByPolicy(url)) {
                reason = "blocked by network security policy: " + describe(throwable);
            } else {
                return;
            }
        } else {
            String text = error == null ? null : String.valueOf(error);
            if (isCleartextBlocked(text)) {
                reason = text;
            } else if (isBlockedByPolicy(url)) {
                reason = "blocked by network security policy: " + text;
            } else {
                return;
            }
        }
        recordVerified(source, url, reason);
    }

    /**
     * 调用方已经确认是被拦的情况，直接落记录（WebView 的 errorCode 分支用）。
     */
    public static void recordVerified(String source, String url, String reason) {
        String key = source + '|' + url;
        synchronized (sReported) {
            if (sReported.containsKey(key)) {
                return;
            }
            if (sReported.size() >= MAX_DEDUP) {
                sReported.clear();
            }
            sReported.put(key, Boolean.TRUE);
        }
        String line = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(new Date())
                + " [" + source + "] " + url + " -> " + flatten(reason);
        NLog.e("cleartext blocked: " + line);
        appendLine(line);
    }

    /**
     * Glide 的异常 message 是多行的，直接落盘会把一条记录拆成好几行，这里压成单行并限长。
     */
    private static String flatten(String text) {
        String flat = text == null ? "" : text.replaceAll("\\s+", " ").trim();
        return flat.length() > 300 ? flat.substring(0, 300) + "..." : flat;
    }

    /** 日志文件位置，排查时直接从这里取。 */
    public static File getLogFile(Context context) {
        File dir = new File(context.getFilesDir(), LOG_DIR);
        if (!dir.exists() && !dir.mkdirs()) {
            return null;
        }
        return new File(dir, LOG_NAME);
    }

    private static String describe(Throwable throwable) {
        Throwable root = throwable;
        for (int depth = 0; root.getCause() != null && depth < 16; depth++) {
            root = root.getCause();
        }
        String message = root.getMessage();
        return root.getClass().getSimpleName() + ": " + (message == null ? "" : message);
    }

    private static void appendLine(String line) {
        Context context = ContextUtils.getApplication();
        if (context == null) {
            return;
        }
        Context appContext = context.getApplicationContext();
        sExecutor.execute(() -> {
            File file = getLogFile(appContext);
            if (file == null) {
                return;
            }
            try {
                trimIfNeeded(file);
                try (Writer writer = new OutputStreamWriter(
                        new FileOutputStream(file, true), StandardCharsets.UTF_8)) {
                    writer.write(line);
                    writer.write('\n');
                }
            } catch (IOException ignored) {
                // 埋点本身不能影响主流程，写不进去就算了
            }
        });
    }

    private static void trimIfNeeded(File file) {
        if (!file.exists() || file.length() <= MAX_BYTES) {
            return;
        }
        byte[] all;
        try (FileInputStream in = new FileInputStream(file)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            all = out.toByteArray();
        } catch (IOException e) {
            return;
        }
        // 从中间往后找一个换行，保证不把半行留下来
        int start = all.length / 2;
        while (start < all.length && all[start] != '\n') {
            start++;
        }
        if (start >= all.length) {
            start = 0;
        }
        int keepFrom = Math.min(start + 1, all.length);
        try (FileOutputStream out = new FileOutputStream(file, false)) {
            out.write(all, keepFrom, all.length - keepFrom);
        } catch (IOException ignored) {
            // 同上
        }
    }
}
