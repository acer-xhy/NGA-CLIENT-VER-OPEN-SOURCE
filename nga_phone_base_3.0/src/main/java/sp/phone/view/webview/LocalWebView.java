package sp.phone.view.webview;

import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.util.AttributeSet;
import android.webkit.DownloadListener;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;

import androidx.annotation.Nullable;

import gov.anzong.androidnga.common.util.LogUtils;
import gov.anzong.androidnga.common.view.WebViewEx;
import sp.phone.common.PhoneConfiguration;

/**
 * @author Justwen
 */
public class LocalWebView extends WebViewEx implements DownloadListener {

    private WebViewClientEx mWebViewClientEx;

    private String mEmotionSize;

    private String mContentData;

    /** 正文第一次画出内容的回调，只触发一次 */
    private Runnable mOnFirstFrame;

    /**
     * 等这个 WebView 第一次把内容画上屏的回调。
     * 用来把「撤掉 loading 遮罩」的时机对齐到正文真正可见的那一刻，
     * 否则骨架先出来、正文空白一两百毫秒，看着就是闪一下。
     */
    public void setOnFirstFrameListener(Runnable listener) {
        mOnFirstFrame = listener;
    }

    /** 由 WebViewClientEx 在 onPageCommitVisible 调用，只会生效一次 */
    public void notifyFirstFrame() {
        Runnable listener = mOnFirstFrame;
        mOnFirstFrame = null;
        if (listener != null) {
            listener.run();
        }
    }

    public LocalWebView(Context context) {
        this(context, null);
    }

    public LocalWebView(Context context, AttributeSet attrs) {
        super(context, attrs);
        initialize();
        setVerticalScrollBarEnabled(false);
    }

    private void initialize() {
        setDownloadListener(this);
        try {
            setLocalMode();
        } catch (Exception e) {
            // 某些机型的WebView不支持以上方法的调用
        }
        mEmotionSize = PhoneConfiguration.getInstance().getEmoticonSize() + "px";
    }

    private void downloadByBrowser(String url) {
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.addCategory(Intent.CATEGORY_BROWSABLE);
        intent.setData(Uri.parse(url));
        getContext().startActivity(intent);
    }

    public void setLocalMode() {
        mWebViewClientEx = new WebViewClientEx();
        setWebViewClient(mWebViewClientEx);
        // 正文图片交给 Glide，统一走 image_manager_disk_cache 这一份缓存
        mWebViewClientEx.setInterceptWebImages(true);

        WebSettings settings = getSettings();
        settings.setJavaScriptEnabled(true);
        addJavascriptInterface(this, "action");
        settings.setTextZoom(PhoneConfiguration.getInstance().getWebViewTextZoom());
        settings.setBlockNetworkImage(true);

        setFocusableInTouchMode(false);
        setFocusable(false);
        setLongClickable(false);
        setBackgroundColor(Color.TRANSPARENT);
    }

    public WebViewClientEx getWebViewClientEx() {
        return mWebViewClientEx;
    }

    @Override
    public void onDownloadStart(String url, String userAgent, String contentDisposition, String mimeType, long contentLength) {
        downloadByBrowser(url);
    }

    @Override
    public void loadDataWithBaseURL(@Nullable String baseUrl, String data, @Nullable String mimeType, @Nullable String encoding, @Nullable String historyUrl) {
        if (data.equals(mContentData)) {
            LogUtils.d("Data is not changed, ignore this update");
            return;
        }
        mContentData = data;
        super.loadDataWithBaseURL(baseUrl, data, mimeType, encoding, historyUrl);
    }

    @JavascriptInterface
    public String getEmotionSize() {
        return mEmotionSize;
    }
}
