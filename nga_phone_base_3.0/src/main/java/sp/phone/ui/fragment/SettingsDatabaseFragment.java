package sp.phone.ui.fragment;

import android.content.Context;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;
import java.util.Locale;

import gov.anzong.androidnga.R;
import gov.anzong.androidnga.base.util.ThreadUtils;
import gov.anzong.androidnga.db.cache.DatabaseUsage;
import gov.anzong.androidnga.db.cache.DatabaseUsageRepository;
import gov.anzong.androidnga.db.cache.TableUsage;

/**
 * 设置 - 数据库占用详情：合计空间 + 每个库每张表的行数与数据量。
 * 统计在后台线程做（会触发 Room 打开与迁移），结果回主线程渲染。
 */
public class SettingsDatabaseFragment extends BaseFragment {

    private LinearLayout mStatsContainer;

    private TextView mTotalView;

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        View rootView = inflater.inflate(R.layout.fragment_settings_database, container, false);
        mStatsContainer = rootView.findViewById(R.id.container_stats);
        mTotalView = rootView.findViewById(R.id.tv_total);
        loadUsage();
        return rootView;
    }

    @Override
    public void onResume() {
        setTitle("数据库占用");
        super.onResume();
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
