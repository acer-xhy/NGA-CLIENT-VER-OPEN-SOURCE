package sp.phone.util;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import com.justwen.androidnga.base.router.Router;

import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import gov.anzong.androidnga.activity.ArticleListActivity;
import gov.anzong.androidnga.activity.TopicListActivity;
import gov.anzong.androidnga.arouter.ARouterConstants;
import gov.anzong.androidnga.base.util.ContextUtils;
import gov.anzong.androidnga.common.R;
import gov.anzong.androidnga.gallery.ImageZoomActivity;

/**
 * 正文与楼中楼里链接的统一路由。
 *
 * 存在意义：同一句「看这个帖子」，在原生渲染的楼层里点击和在 WebView 楼层里点击必须
 * 落到同一个内部页面。两条通道各写一套判断，迟早会出现一边进帖子、一边跳浏览器的割裂。
 *
 * 域名集合沿用 {@code nga_domain_no_http}：与登录态、请求域保持同一份来源，
 * 换域名时不会只剩一半判断生效。这里不用静态块读资源，改为首次调用时懒加载——
 * 静态块要求 Application 已经初始化完毕，而 Compose 楼层有可能在更早的时机被构造。
 *
 * @see sp.phone.view.webview.WebViewClientEx#shouldOverrideUrlLoading
 */
public final class NgaLinkRouter {

    private static final String NGA_READ = "/read.php?";

    private static final String NGA_THREAD = "/thread.php?";

    private static final String NGA_USER_PROFILE = "/nuke.php?func=ucp&username=";

    private static final String NGA_USER_PROFILE_END = "&";

    private static final String BILIBILI_PACKAGE = "tv.danmaku.bili";

    private static final Pattern BILIBILI_VIDEO_ID =
            Pattern.compile("(?:https?://)?(?:www\\.|m\\.)?bilibili\\.com/video/(BV[0-9A-Za-z]{10}|av\\d+)",
                    Pattern.CASE_INSENSITIVE);

    private static final String[] SUFFIX_IMAGE = {
            ".gif", ".jpg", ".png", ".jpeg", ".bmp", ".webp"
    };

    private static String[] sReadPrefix;

    private static String[] sThreadPrefix;

    private static String[] sProfileStart;

    private NgaLinkRouter() {
    }

    private static synchronized void ensurePrefixes() {
        if (sReadPrefix != null) {
            return;
        }
        String[] domains = ContextUtils.getContext().getResources()
                .getStringArray(R.array.nga_domain_no_http);
        sReadPrefix = new String[domains.length];
        sThreadPrefix = new String[domains.length];
        sProfileStart = new String[domains.length];
        for (int i = 0; i < domains.length; i++) {
            sReadPrefix[i] = domains[i] + NGA_READ;
            sThreadPrefix[i] = domains[i] + NGA_THREAD;
            sProfileStart[i] = domains[i] + NGA_USER_PROFILE;
        }
    }

    /**
     * 打开一个正文里出现的链接。
     *
     * @return true 表示已由应用内页面消化；false 表示这是外部链接，调用方自行决定（通常是交给浏览器）
     */
    public static boolean open(Context context, String rawUrl) {
        return open(context, rawUrl, null);
    }

    /**
     * @param imgUrls 当前楼层的图片地址（用于看图页左右翻页），可为 null
     */
    public static boolean open(Context context, String rawUrl, List<String> imgUrls) {
        if (context == null || rawUrl == null || rawUrl.trim().isEmpty()) {
            return false;
        }
        String url = rawUrl.trim();
        if (!url.startsWith("http") && !url.startsWith("market")) {
            url = "http://" + url;
        }
        ensurePrefixes();

        for (String read : sReadPrefix) {
            if (startsWithDomain(url, read)) {
                Intent intent = new Intent();
                intent.setData(Uri.parse(url));
                // 从回帖界面点进来时，目标楼层页要保留回帖入口
                intent.putExtra("fromreplyactivity", 1);
                intent.setClass(context, ArticleListActivity.class);
                context.startActivity(intent);
                return true;
            }
        }

        for (String thread : sThreadPrefix) {
            if (startsWithDomain(url, thread)) {
                Intent intent = new Intent();
                intent.setData(Uri.parse(url));
                intent.setClass(context, TopicListActivity.class);
                context.startActivity(intent);
                return true;
            }
        }

        for (String suffix : SUFFIX_IMAGE) {
            if (url.endsWith(suffix)) {
                context.startActivity(buildGalleryIntent(context, url, imgUrls));
                return true;
            }
        }

        if (openBilibili(context, url)) {
            return true;
        }

        if (openProfile(context, url)) {
            return true;
        }

        // 外部链接：不在这一层兜底，让调用方按自己的渠道打开（WebView 走 ACTION_VIEW，Compose 同理）
        return false;
    }

    /**
     * 图片链接进看图页。当前地址必须出现在列表里，否则看图页的「当前项」会落到别处。
     */
    private static Intent buildGalleryIntent(Context context, String url, List<String> imgUrls) {
        String[] urls;
        if (imgUrls == null || imgUrls.isEmpty() || !imgUrls.contains(url)) {
            urls = new String[]{url};
        } else {
            urls = imgUrls.toArray(new String[0]);
        }
        Intent intent = new Intent();
        intent.putExtra(ImageZoomActivity.KEY_GALLERY_URLS, urls);
        intent.putExtra(ImageZoomActivity.KEY_GALLERY_CUR_URL, url);
        intent.setClass(context, ImageZoomActivity.class);
        return intent;
    }

    /**
     * B 站视频优先拉起客户端；没有装或解析不出 id 时返回 false，回到外部打开。
     *
     * 不用 resolveActivity 预检：targetSdk 30+ 的包可见性会让它返回 null，
     * 从而误判成「没装 B 站」。直接 startActivity，失败再兜底。
     */
    private static boolean openBilibili(Context context, String url) {
        if (!url.contains("bilibili.com/video/") && !url.contains("b23.tv")) {
            return false;
        }
        String target;
        Matcher matcher = BILIBILI_VIDEO_ID.matcher(url);
        if (matcher.find()) {
            target = "bilibili://video/" + matcher.group(1);
        } else if (url.contains("b23.tv")) {
            target = url.startsWith("http") ? url : "https://" + url;
        } else {
            return false;
        }
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(target));
        intent.setPackage(BILIBILI_PACKAGE);
        try {
            context.startActivity(intent);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean openProfile(Context context, String url) {
        for (String start : sProfileStart) {
            if (!url.contains(start)) {
                continue;
            }
            String data = StringUtils.getStringBetween(url, 0, start, NGA_USER_PROFILE_END).result;
            try {
                data = URLDecoder.decode(data, "utf-8");
            } catch (UnsupportedEncodingException e) {
                e.printStackTrace();
            }
            if (data != null && !data.isEmpty()) {
                Router.build(ARouterConstants.ACTIVITY_PROFILE)
                        .withString("mode", "username")
                        .withString("username", data)
                        .navigation(context);
            }
            return true;
        }
        return false;
    }

    /**
     * 前缀里不带协议，比对时跳过 url 自己的 http:// 或 https://。
     */
    private static boolean startsWithDomain(String url, String prefix) {
        return url.startsWith(prefix, "http://".length())
                || url.startsWith(prefix, "https://".length());
    }

    /**
     * 外部链接的兜底打开，供 Compose 这类需要自己收尾的调用方复用。
     */
    public static void openExternally(Context context, String url) {
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
        try {
            context.startActivity(intent);
        } catch (ActivityNotFoundException e) {
            e.printStackTrace();
        }
    }
}
