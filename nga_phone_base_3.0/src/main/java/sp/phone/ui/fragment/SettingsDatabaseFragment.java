package sp.phone.ui.fragment;

import android.content.Context;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;
import java.util.Locale;

import gov.anzong.androidnga.R;
import gov.anzong.androidnga.base.util.ThreadUtils;
import gov.anzong.androidnga.base.util.ToastUtils;
import gov.anzong.androidnga.db.cache.CacheStorageRepository;
import gov.anzong.androidnga.db.cache.DatabaseUsage;
import gov.anzong.androidnga.db.cache.DatabaseUsageRepository;
import gov.anzong.androidnga.db.cache.TableUsage;
import sp.phone.ui.fragment.dialog.AlertDialogFragment;

/**
 * 设置 - 数据库占用详情：合计空间 + 每个库每张表的行数与数据量。
 * 统计在后台线程做（会触发 Room 打开与迁移），结果回主线程渲染。
 */
public class SettingsDatabaseFragment extends BaseFragment {

    private LinearLayout mStatsContainer;

    private TextView mTotalView;

    private TextView mClearPostsView;

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        View rootView = inflater.inflate(R.layout.fragment_settings_database, container, false);
        mStatsContainer = rootView.findViewById(R.id.container_stats);
        mTotalView = rootView.findViewById(R.id.tv_total);
        mClearPostsView = rootView.findViewById(R.id.btn_clear_posts);
        mClearPostsView.setOnClickListener(view -> showClearPostDialog());
        loadUsage();
        return rootView;
    }

    @Override
    public void onResume() {
        setTitle(getTitleText());
        super.onResume();
    }

    private String getTitleText() {
        Bundle arguments = getArguments();
        String title = arguments == null ? null : arguments.getString("title");
        return TextUtils.isEmpty(title) ? "数据库占用" : title;
    }

    private void showClearPostDialog() {
        AlertDialogFragment dialogFragment = AlertDialogFragment.create(
                "清理帖子数据",
                "将清空本地缓存库中的全部帖子数据：楼层正文（cache_post）、页信息（cache_page）、"
                        + "帖子列表与阅读进度（cache_topic），并压缩数据库文件。"
                        + "账号、收藏、版面列表不受影响；清理后「我的缓存」会变空，"
                        + "再次打开帖子会重新下载，清理前缓存的正文无法再离线查看。");
        dialogFragment.setPositiveClickListener((dialog, which) -> clearPostCache());
        dialogFragment.show(getParentFragmentManager(), "clear_post_cache_detail");
    }

    private void clearPostCache() {
        if (getContext() == null) {
            return;
        }
        final Context appContext = getContext().getApplicationContext();
        ToastUtils.info("正在清理帖子数据…");
        ThreadUtils.postOnSubThread(() -> {
            final boolean success = CacheStorageRepository.INSTANCE.clearPostCache(appContext);
            ThreadUtils.postOnMainThread(() -> {
                if (isAdded()) {
                    if (success) {
                        ToastUtils.success("帖子数据已清理");
                    } else {
                        ToastUtils.error("帖子数据清理失败，请稍后重试");
                    }
                    loadUsage();
                }
            });
        });
    }

    private void loadUsage() {
        if (getContext() == null) {
            return;
        }
        final Context appContext = getContext().getApplicationContext();
        ThreadUtils.postOnSubThread(() -> {
            final List<DatabaseUsage> usageList = DatabaseUsageRepository.INSTANCE.load(appContext);
            ThreadUtils.postOnMainThread(() -> render(usageList));
        });
    }

    private void render(List<DatabaseUsage> usageList) {
        if (!isAdded() || mStatsContainer == null || mTotalView == null) {
            return;
        }
        long total = 0;
        for (DatabaseUsage usage : usageList) {
            total += usage.getFileBytes();
        }
        mTotalView.setText("合计占用 " + formatSize(total));
        mStatsContainer.removeAllViews();
        for (DatabaseUsage usage : usageList) {
            addRow(usage.getLabel() + "（" + usage.getFileName() + "）", formatSize(usage.getFileBytes()), true);
            for (TableUsage table : usage.getTables()) {
                addRow("    " + table.getTable(),
                        table.getRows() + " 行 · " + formatSize(table.getBytes()), false);
            }
        }
    }

    private void addRow(String name, String value, boolean header) {
        View row = LayoutInflater.from(getContext())
                .inflate(R.layout.item_settings_database_stat, mStatsContainer, false);
        TextView nameView = row.findViewById(R.id.tv_name);
        TextView valueView = row.findViewById(R.id.tv_value);
        nameView.setText(name);
        valueView.setText(value);
        if (header) {
            nameView.setTypeface(Typeface.DEFAULT_BOLD);
            valueView.setTypeface(Typeface.DEFAULT_BOLD);
        }
        mStatsContainer.addView(row);
    }

    private String formatSize(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1024L * 1024) {
            return String.format(Locale.getDefault(), "%.1f KB", bytes / 1024.0);
        }
        if (bytes < 1024L * 1024 * 1024) {
            return String.format(Locale.getDefault(), "%.1f MB", bytes / (1024.0 * 1024));
        }
        return String.format(Locale.getDefault(), "%.2f GB", bytes / (1024.0 * 1024 * 1024));
    }
}

