package gov.anzong.androidnga.gallery;

import android.os.Bundle;
import android.util.DisplayMetrics;
import android.util.SparseArray;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.viewpager.widget.PagerAdapter;
import androidx.viewpager.widget.ViewPager;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.request.RequestOptions;
import com.github.chrisbanes.photoview.PhotoView;

import java.io.File;
import java.util.List;

import gov.anzong.androidnga.R;
import gov.anzong.androidnga.activity.BaseActivity;
import gov.anzong.androidnga.base.util.ThreadUtils;
import gov.anzong.androidnga.base.util.ToastUtils;
import gov.anzong.androidnga.db.cache.CacheStorageRepository;

/**
 * 缓存图片的大图查看：左右滑动切换，只读。
 *
 * <p>和帖子里的 {@link ImageZoomActivity} 分开，是因为这里看的是本地缓存文件，
 * 不需要保存、分享和「下载全部」；同样关掉磁盘缓存策略，避免把文件又缓存一份。
 *
 * <p>PhotoView 在按下时就禁止父级拦截，图片铺满屏幕时 ViewPager 收不到手势，
 * 所以横滑翻页在这里兜底判断：手指抬起时若位移够大且当前没有缩放，就直接切页。
 */
public class GlideCacheImageViewerActivity extends BaseActivity {

    public static final String EXTRA_INDEX = "extra_index";

    /** 横滑翻页的触发宽度，取 ViewPager 宽度的 15%，避免误触。 */
    private static final float SWIPE_THRESHOLD_RATIO = 0.15f;

    private static final float UNZOOMED_SCALE = 1.01f;

    private List<File> mFiles;

    private ViewPager mViewPager;

    private LocalImageAdapter mAdapter;

    private float mDownX;

    private float mDownY;

    private int mDownItem;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        setToolbarEnabled(true);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_image_zoom);
        setupToolbar();

        loadFiles(Math.max(0, getIntent().getIntExtra(EXTRA_INDEX, 0)));
    }

    /**
     * 缓存条目多的时候上千张，调用方只传位置，这里按同一个目录、同一种排序重新读一遍，
     * 跨进程只传一个 int，避免 Intent 超出 Binder 的传输上限。
     */
    private void loadFiles(int index) {
        findViewById(R.id.progress).setVisibility(View.VISIBLE);
        ThreadUtils.postOnSubThread(() -> {
            List<File> files = CacheStorageRepository.INSTANCE.listGlideCacheFiles(getApplicationContext());
            ThreadUtils.postOnMainThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                if (files.isEmpty()) {
                    ToastUtils.error("缓存图片不存在或已被清理");
                    finish();
                    return;
                }
                findViewById(R.id.progress).setVisibility(View.GONE);
                showPager(files, Math.min(index, files.size() - 1));
            });
        });
    }

    private void showPager(List<File> files, int index) {
        mFiles = files;
        mAdapter = new LocalImageAdapter();
        mViewPager = findViewById(R.id.gallery);
        mViewPager.setAdapter(mAdapter);
        mViewPager.setCurrentItem(index);
        mDownItem = index;
        updateTitle(index);
        mViewPager.addOnPageChangeListener(new ViewPager.SimpleOnPageChangeListener() {
            @Override
            public void onPageSelected(int position) {
                updateTitle(position);
            }
        });
    }

    private void updateTitle(int index) {
        setTitle((index + 1) + " / " + mFiles.size());
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (mViewPager != null && mAdapter != null) {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    mDownX = ev.getX();
                    mDownY = ev.getY();
                    mDownItem = mViewPager.getCurrentItem();
                    break;
                case MotionEvent.ACTION_UP:
                    handleSwipeFallback(ev);
                    break;
                default:
                    break;
            }
        }
        return super.dispatchTouchEvent(ev);
    }

    /**
     * 图片区域内横滑时 PhotoView 会吃掉手势，ViewPager 自己切不动。
     * 这里在手势结束时补一次：已经切过页就不重复切，图片放大了也不切（那是在平移）。
     */
    private void handleSwipeFallback(MotionEvent up) {
        int current = mViewPager.getCurrentItem();
        if (current != mDownItem) {
            return;
        }
        PhotoView photoView = mAdapter.getPhotoView(current);
        if (photoView == null || isZoomed(photoView)) {
            return;
        }
        float dx = up.getX() - mDownX;
        float dy = up.getY() - mDownY;
        int threshold = Math.round(mViewPager.getWidth() * SWIPE_THRESHOLD_RATIO);
        if (Math.abs(dx) < threshold || Math.abs(dx) < Math.abs(dy) * 2) {
            return;
        }
        int target = dx < 0 ? current + 1 : current - 1;
        if (target >= 0 && target < mFiles.size()) {
            mViewPager.setCurrentItem(target, true);
        }
    }

    private boolean isZoomed(PhotoView photoView) {
        try {
            return photoView.getScale() > UNZOOMED_SCALE;
        } catch (IllegalStateException e) {
            // 还没挂上矩阵，按未放大处理
            return false;
        }
    }

    private class LocalImageAdapter extends PagerAdapter {

        private final SparseArray<PhotoView> mViews = new SparseArray<>();

        PhotoView getPhotoView(int position) {
            return mViews.get(position);
        }

        @Override
        public int getCount() {
            return mFiles.size();
        }

        @NonNull
        @Override
        public Object instantiateItem(@NonNull ViewGroup container, int position) {
            PhotoView photoView = new PhotoView(container.getContext());
            photoView.setMaximumScale(10.0f);
            container.addView(photoView,
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            mViews.put(position, photoView);

            // 与帖子大图一致：按屏幕 2 倍解码，双指放大后仍够清晰，且不炸内存
            DisplayMetrics metrics = container.getResources().getDisplayMetrics();
            int targetWidth = Math.min(metrics.widthPixels * 2, 4096);
            int targetHeight = Math.min(metrics.heightPixels * 2, 4096);
            Glide.with(photoView)
                    .load(mFiles.get(position))
                    .diskCacheStrategy(DiskCacheStrategy.NONE)
                    .apply(RequestOptions.fitCenterTransform().override(targetWidth, targetHeight))
                    .into(photoView);
            return photoView;
        }

        @Override
        public void destroyItem(@NonNull ViewGroup container, int position, @NonNull Object object) {
            View view = (View) object;
            mViews.remove(position);
            Glide.with(view.getContext().getApplicationContext()).clear(view);
            container.removeView(view);
        }

        @Override
        public boolean isViewFromObject(@NonNull View view, @NonNull Object object) {
            return view == object;
        }
    }
}
