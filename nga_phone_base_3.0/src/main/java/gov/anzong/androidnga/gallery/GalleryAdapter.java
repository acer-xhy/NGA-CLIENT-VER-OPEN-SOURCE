package gov.anzong.androidnga.gallery;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.util.DisplayMetrics;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.viewpager.widget.PagerAdapter;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.DataSource;
import com.bumptech.glide.load.engine.GlideException;
import com.bumptech.glide.load.resource.gif.GifDrawable;
import com.bumptech.glide.request.RequestListener;
import com.bumptech.glide.request.RequestOptions;
import com.bumptech.glide.request.target.CustomTarget;
import com.bumptech.glide.request.target.Target;
import com.bumptech.glide.request.transition.Transition;
import com.github.chrisbanes.photoview.PhotoView;

/**
 * 浏览
 * Created by elrond on 2017/10/13.
 */

public class GalleryAdapter extends PagerAdapter {

    private Context mContext;

    private String[] mGalleryUrls;

    public GalleryAdapter(Context context, String[] galleryUrls) {
        mContext = context;
        mGalleryUrls = galleryUrls;
    }

    @Override
    public int getCount() {
        return mGalleryUrls.length;
    }

    @Override
    public View instantiateItem(ViewGroup container, int position) {
        PhotoView photoView = new PhotoView(container.getContext());
        photoView.setMaximumScale(10.0f);
        String url = mGalleryUrls[position];
        container.addView(photoView, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);

        // 按屏幕 2 倍解码：1080×2220 约 36 MB/张，比原图安全，双指放大 2–3 倍也更清晰。
        // 上限 4096，避免高分辨率设备生成过大的 Bitmap；ViewPager 邻页仍会各自占用一份。
        DisplayMetrics metrics = container.getResources().getDisplayMetrics();
        int targetWidth = Math.min(metrics.widthPixels * 2, 4096);
        int targetHeight = Math.min(metrics.heightPixels * 2, 4096);

        Glide.with(photoView)
                .load(url)
                .listener(mRequestListener)
                .apply(RequestOptions.fitCenterTransform().override(targetWidth, targetHeight))
                .into(photoView);
        return photoView;
    }

    @Override
    public void destroyItem(ViewGroup container, int position, Object object) {
        View view = (View) object;
        Glide.with(view.getContext().getApplicationContext()).clear(view);
        container.removeView(view);
    }

    @Override
    public boolean isViewFromObject(View view, Object object) {
        return view == object;
    }

    private RequestListener<Drawable> mRequestListener = new RequestListener<Drawable>() {
        @Override
        public boolean onLoadFailed(@Nullable GlideException e, Object o, Target<Drawable> target, boolean b) {
            return false;
        }

        @Override
        public boolean onResourceReady(Drawable drawable, Object o, Target<Drawable> target, DataSource dataSource, boolean b) {
            callbackActivity();
            return false;
        }

    };

    private void callbackActivity() {
        ((ImageZoomActivity) mContext).hideLoading();
    }
}
