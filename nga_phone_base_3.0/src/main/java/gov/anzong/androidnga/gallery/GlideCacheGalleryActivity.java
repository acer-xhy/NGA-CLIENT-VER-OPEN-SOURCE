package gov.anzong.androidnga.gallery;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AlertDialog;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;

import java.io.File;
import java.util.List;

import gov.anzong.androidnga.R;
import gov.anzong.androidnga.activity.BaseActivity;
import gov.anzong.androidnga.base.util.ThreadUtils;
import gov.anzong.androidnga.base.util.ToastUtils;
import gov.anzong.androidnga.db.cache.CacheStorageRepository;

/**
 * 缓存管理 - 图片缓存：把 Glide 磁盘缓存里的条目按四列网格展示。
 *
 * <p>点击看大图，长按进入多选，可全选后批量删除。删除只针对磁盘条目，
 * 删完清一次内存缓存，避免网格继续显示已经删掉的文件。
 */
public class GlideCacheGalleryActivity extends BaseActivity implements GlideCacheImageAdapter.Listener {

    private static final int GRID_SPAN = 4;

    private RecyclerView mRecyclerView;

    private GlideCacheImageAdapter mAdapter;

    private View mEmptyView;

    private View mProgress;

    private View mBottomBar;

    private TextView mSelectionCount;

    private TextView mSelectAllAction;

    private TextView mDeleteAction;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        setToolbarEnabled(true);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_glide_cache_gallery);
        setupActionBar();
        initViews();
        loadFiles();
    }

    private void initViews() {
        mRecyclerView = findViewById(R.id.recycler);
        mEmptyView = findViewById(R.id.empty_view);
        mProgress = findViewById(R.id.progress);
        mBottomBar = findViewById(R.id.bottom_bar);
        mSelectionCount = findViewById(R.id.selection_count);
        mSelectAllAction = findViewById(R.id.action_select_all);
        mDeleteAction = findViewById(R.id.action_delete);

        mAdapter = new GlideCacheImageAdapter(this);
        mRecyclerView.setLayoutManager(new GridLayoutManager(this, GRID_SPAN));
        mRecyclerView.setAdapter(mAdapter);
        // 列宽要等 RecyclerView 布局完成才拿得到，布局回调里再算一次，post 出去避免在布局过程中刷新
        mRecyclerView.addOnLayoutChangeListener((v, left, top, right, bottom,
                                                 oldLeft, oldTop, oldRight, oldBottom) -> {
            int width = right - left - mRecyclerView.getPaddingLeft() - mRecyclerView.getPaddingRight();
            if (width > 0) {
                mRecyclerView.post(() -> mAdapter.setItemSize(width / GRID_SPAN));
            }
        });

        mSelectAllAction.setOnClickListener(v ->
                mAdapter.selectAll(!mAdapter.isAllSelected()));
        mDeleteAction.setOnClickListener(v -> confirmDelete());

        // 多选时返回键先退出多选，而不是直接关页面
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (mAdapter.isSelectionMode()) {
                    mAdapter.exitSelectionMode();
                    return;
                }
                setEnabled(false);
                getOnBackPressedDispatcher().onBackPressed();
            }
        });
    }

    private void loadFiles() {
        mProgress.setVisibility(View.VISIBLE);
        ThreadUtils.postOnSubThread(() -> {
            List<File> files = CacheStorageRepository.INSTANCE.listGlideCacheFiles(getApplicationContext());
            long bytes = 0L;
            for (File file : files) {
                bytes += file.length();
            }
            final long totalBytes = bytes;
            ThreadUtils.postOnMainThread(() -> {
                if (isFinishing()) {
                    return;
                }
                mProgress.setVisibility(View.GONE);
                mAdapter.submit(files);
                mEmptyView.setVisibility(files.isEmpty() ? View.VISIBLE : View.GONE);
                updateTitle(files.size(), totalBytes);
                updateBottomBar();
            });
        });
    }

    private void updateTitle(int count, long bytes) {
        ActionBar actionBar = getSupportActionBar();
        if (actionBar == null) {
            return;
        }
        actionBar.setTitle("图片缓存");
        actionBar.setSubtitle(count == 0
                ? "暂无缓存图片"
                : "共 " + count + " 张 · " + CacheStorageRepository.INSTANCE.formatBytes(bytes));
    }

    private void updateBottomBar() {
        boolean selectionMode = mAdapter.isSelectionMode();
        mBottomBar.setVisibility(selectionMode ? View.VISIBLE : View.GONE);
        ActionBar actionBar = getSupportActionBar();
        if (!selectionMode) {
            if (actionBar != null) {
                actionBar.setTitle("图片缓存");
            }
            return;
        }
        int selected = mAdapter.getSelectedCount();
        mSelectionCount.setText("已选 " + selected + " / " + mAdapter.getItemCount());
        mSelectAllAction.setText(mAdapter.isAllSelected() ? "取消全选" : "全选");
        mDeleteAction.setEnabled(selected > 0);
        mDeleteAction.setAlpha(selected > 0 ? 1f : 0.5f);
        if (actionBar != null) {
            actionBar.setTitle("已选 " + selected + " 张");
        }
    }

    private void confirmDelete() {
        List<File> files = mAdapter.getSelectedFiles();
        if (files.isEmpty()) {
            return;
        }
        long bytes = 0L;
        for (File file : files) {
            bytes += file.length();
        }
        new AlertDialog.Builder(this)
                .setTitle("删除图片缓存")
                .setMessage("将删除选中的 " + files.size() + " 张图片（"
                        + CacheStorageRepository.INSTANCE.formatBytes(bytes) + "）。"
                        + "删除后再次浏览对应页面会从网络重新加载。")
                .setPositiveButton("删除", (dialog, which) -> deleteFiles(files))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void deleteFiles(List<File> files) {
        mProgress.setVisibility(View.VISIBLE);
        ThreadUtils.postOnSubThread(() -> {
            int deleted = CacheStorageRepository.INSTANCE.deleteGlideCacheFiles(files);
            ThreadUtils.postOnMainThread(() -> {
                // 内存缓存里还留着刚删的文件，主线程清一次，否则网格会继续显示它们
                Glide.get(getApplicationContext()).clearMemory();
                mProgress.setVisibility(View.GONE);
                if (deleted > 0) {
                    ToastUtils.success("已删除 " + deleted + " 张图片缓存");
                } else {
                    ToastUtils.error("没有删除成功，请稍后重试");
                }
                loadFiles();
            });
        });
    }

    @Override
    public void onItemClick(int position) {
        List<File> files = mAdapter.getAllFiles();
        String[] paths = new String[files.size()];
        for (int i = 0; i < files.size(); i++) {
            paths[i] = files.get(i).getAbsolutePath();
        }
        Intent intent = new Intent(this, GlideCacheImageViewerActivity.class);
        intent.putExtra(GlideCacheImageViewerActivity.EXTRA_PATHS, paths);
        intent.putExtra(GlideCacheImageViewerActivity.EXTRA_INDEX, position);
        startActivity(intent);
    }

    @Override
    public void onItemLongClick(int position) {
        mAdapter.enterSelectionMode(position);
    }

    @Override
    public void onSelectionChanged() {
        updateBottomBar();
    }
}
