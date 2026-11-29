package sp.phone.view.webview;

import android.content.Context;
import android.net.Uri;
import android.text.TextUtils;
import android.util.Log;
import android.webkit.MimeTypeMap;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;

import androidx.annotation.Nullable;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.load.model.GlideUrl;
import com.bumptech.glide.load.model.LazyHeaders;
import com.bumptech.glide.request.FutureTarget;
import com.bumptech.glide.request.RequestOptions;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * 正文 WebView 的图片统一交给 Glide 加载。
 *
 * <p>命中 Glide 磁盘缓存时直接把文件读出来交给 WebView，未命中时由 Glide 下载并写入同一份缓存，
 * 这样图片在本地只保留一份，缓存管理里的「图片缓存」统计也就是全部图片体积。</p>
 *
 * <p>只处理 http/https 的非主框架图片请求：Accept 头含 image，或 URL 路径以图片后缀结尾。
 * HTML、JS、CSS、字体一律返回 null，交给 WebView 自己处理。</p>
 *
 * <p>两条必须守住的前提：</p>
 * <ul>
 *     <li>本方法运行在 WebView 的非 UI 线程，可以阻塞等待 Glide 结果，但必须设超时，不能长期占住该线程。</li>
 *     <li>请求头要原样带上 WebView 会发的 User-Agent / Referer，少了它们部分图床会回 403；
 *     即使失败也有回退，但会变成「Glide 失败一次 + WebView 再下一次」的双份流量。</li>
 * </ul>
 *
 * <p>任何异常都返回 null：WebView 会按原逻辑自己去取，宁可多下一次，也不能让图片整块空白。</p>
 */
public final class WebImageInterceptor {

    private static final String TAG = "WebImageInterceptor";

    /**
     * 单张图片最多阻塞这么久。正文一页最多 20 层楼，图片请求是并发进来的，
     * 单个请求卡太久会占满 WebView 的资源加载线程，反而拖慢整页。
     */
    private static final long TIMEOUT_SECONDS = 10L;

    private static final String[] IMAGE_SUFFIXES = {
            ".jpg", ".jpeg", ".png", ".gif", ".webp", ".bmp"
    };

    private static volatile String sDefaultUserAgent;

    private WebImageInterceptor() {
    }

    public static boolean isImageRequest(@Nullable WebResourceRequest request) {
        if (request == null) {
            return false;
        }
        Uri uri = request.getUrl();
        if (uri == null) {
            return false;
        }
        String scheme = uri.getScheme();
        if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
            return false;
        }
        // 主框架是整页 HTML，绝不拦截
        if (request.isForMainFrame()) {
            return false;
        }
        String accept = header(request, "Accept");
        if (accept != null && accept.toLowerCase(Locale.US).contains("image")) {
            return true;
        }
        return hasImageSuffix(uri.getPath());
    }

    /**
     * 交给 Glide 取图。
     *
     * @return 可直接交给 WebView 的响应；失败返回 null，由 WebView 走原生加载。
     */
    @Nullable
    public static WebResourceResponse load(@Nullable Context context, @Nullable WebResourceRequest request) {
        if (context == null || request == null) {
            return null;
        }
        String url = request.getUrl().toString();
        Context appContext = context.getApplicationContext();
        FutureTarget<File> future = null;
        File file;
        try {
            future = Glide.with(appContext)
                    .asFile()
                    .load(buildGlideUrl(context, request))
                    .apply(new RequestOptions().diskCacheStrategy(DiskCacheStrategy.DATA))
                    .submit();
            file = future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (Throwable e) {
            // 网络错误、403、超时都落到这里：先取消请求，再交给 WebView 原生加载。
            Log.w(TAG, "glide load failed, fallback to webview: " + url, e);
            if (future != null) {
                Glide.with(appContext).clear(future);
            }
            return null;
        }
        if (file == null || !file.isFile() || file.length() <= 0L) {
            return null;
        }
        InputStream stream;
        try {
            stream = new FileInputStream(file);
        } catch (IOException e) {
            Log.w(TAG, "open cached file failed: " + url, e);
            return null;
        }
        String mimeType = resolveMimeType(url, file);
        Map<String, String> responseHeaders = new HashMap<>(2);
        responseHeaders.put("Content-Length", String.valueOf(file.length()));
        return new WebResourceResponse(mimeType, "UTF-8", 200, "OK", responseHeaders, stream);
    }

    /**
     * 用 GlideUrl 携带请求头：Glide 的缓存键会把 URL 与请求头一起算进去，
     * 同一个 URL 每次都带同一套头，键就是稳定的，不会出现「同一张图反复下载」。
     */
    private static GlideUrl buildGlideUrl(Context context, WebResourceRequest request) {
        String url = request.getUrl().toString();
        LazyHeaders.Builder builder = new LazyHeaders.Builder();
        String userAgent = header(request, "User-Agent");
        if (TextUtils.isEmpty(userAgent)) {
            userAgent = defaultUserAgent(context);
        }
        if (!TextUtils.isEmpty(userAgent)) {
            builder.setHeader("User-Agent", userAgent);
        }
        String referer = header(request, "Referer");
        if (!TextUtils.isEmpty(referer)) {
            builder.setHeader("Referer", referer);
        }
        return new GlideUrl(url, builder.build());
    }

    private static String defaultUserAgent(Context context) {
        String cached = sDefaultUserAgent;
        if (!TextUtils.isEmpty(cached)) {
            return cached;
        }
        try {
            cached = WebSettings.getDefaultUserAgent(context.getApplicationContext());
            sDefaultUserAgent = cached;
        } catch (Throwable e) {
            Log.w(TAG, "read default user agent failed", e);
        }
        return cached;
    }

    /**
     * 请求头大小写在各家 WebView 实现里不统一，统一按忽略大小写查。
     */
    @Nullable
    private static String header(WebResourceRequest request, String name) {
        Map<String, String> headers = request.getRequestHeaders();
        if (headers == null || headers.isEmpty()) {
            return null;
        }
        String direct = headers.get(name);
        if (direct != null) {
            return direct;
        }
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            if (name.equalsIgnoreCase(entry.getKey())) {
                return entry.getValue();
            }
        }
        return null;
    }

    private static boolean hasImageSuffix(String path) {
        if (TextUtils.isEmpty(path)) {
            return false;
        }
        String lower = path.toLowerCase(Locale.US);
        for (String suffix : IMAGE_SUFFIXES) {
            if (lower.endsWith(suffix)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 优先按扩展名取类型；扩展名不认识时读文件头猜，避免把 webp / bmp 当 jpeg 交出去。
     */
    private static String resolveMimeType(String url, File file) {
        Uri uri = Uri.parse(url);
        String path = uri.getPath();
        if (!TextUtils.isEmpty(path)) {
            int dot = path.lastIndexOf('.');
            if (dot >= 0 && dot < path.length() - 1) {
                String extension = path.substring(dot + 1).toLowerCase(Locale.US);
                String mimeType = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension);
                if (mimeType != null && mimeType.startsWith("image/")) {
                    return mimeType;
                }
            }
        }
        return sniffMimeType(file);
    }

    private static String sniffMimeType(File file) {
        try (InputStream in = new FileInputStream(file)) {
            byte[] head = new byte[12];
            int read = in.read(head);
            if (read >= 8
                    && (head[0] & 0xFF) == 0x89 && head[1] == 'P' && head[2] == 'N' && head[3] == 'G') {
                return "image/png";
            }
            if (read >= 3 && (head[0] & 0xFF) == 0xFF && (head[1] & 0xFF) == 0xD8) {
                return "image/jpeg";
            }
            if (read >= 6 && head[0] == 'G' && head[1] == 'I' && head[2] == 'F') {
                return "image/gif";
            }
            if (read >= 12 && head[0] == 'R' && head[1] == 'I' && head[8] == 'W' && head[9] == 'E') {
                return "image/webp";
            }
            if (read >= 2 && head[0] == 'B' && head[1] == 'M') {
                return "image/bmp";
            }
        } catch (IOException e) {
            Log.w(TAG, "sniff mime type failed: " + file.getName(), e);
        }
        return "image/jpeg";
    }
}
