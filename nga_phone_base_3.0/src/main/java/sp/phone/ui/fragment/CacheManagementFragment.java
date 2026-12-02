package sp.phone.ui.fragment;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.webkit.WebView;

import androidx.annotation.Nullable;
import androidx.preference.EditTextPreference;
import androidx.preference.Preference;

import com.bumptech.glide.Glide;

import gov.anzong.androidnga.R;
import gov.anzong.androidnga.activity.LauncherSubActivity;
import gov.anzong.androidnga.base.util.ThreadUtils;
import gov.anzong.androidnga.base.util.ToastUtils;
import gov.anzong.androidnga.db.cache.CacheStorageRepository;
import gov.anzong.androidnga.db.cache.CacheStorageStats;
import gov.anzong.androidnga.gallery.GlideCacheGalleryActivity;
import gov.anzong.androidnga.ui.fragment.BasePreferenceFragment;
import gov.anzong.androidnga.util.GlideCacheConfig;
import sp.phone.common.UpdateChecker;
import sp.phone.ui.fragment.dialog.AlertDialogFragment;

/**
 * 抽屉 - 缓存管理：数据库、图片、其他缓存的真实占用。
 * 数据库行进入现有「数据库占用」详情，展示每个库、每张表的行数与数据量。
 */
public class CacheManagementFragment extends BasePreferenceFragment {

    private static final String KEY_TOTAL = "cache_total";

    private static final String KEY_DATABASE = "cache_database";

    private static final String KEY_DATABASE_POST = "cache_database_post";

    private static final String KEY_HISTORY = "cache_history";

    private static final String KEY_IMAGE = "cache_image";

    private static final String KEY_IMAGE_GALLERY = "cache_image_gallery";

    private static final String KEY_IMAGE_LIMIT = "cache_image_limit";

    private static final String KEY_WEBVIEW = "cache_webview";

    private static final String KEY_WEBVIEW_DATA = "cache_webview_data";

    private static final String KEY_UPDATE = "cache_update";

    private static final String KEY_LEGACY = "cache_legacy";

    private static final String KEY_BOARD = "cache_board";

    private static final String KEY_OTHER = "cache_other";

    private volatile int mLoadGeneration;

    private long mLastImageBytes;

    private boolean mStatsLoaded;

    @Override
    public void onCreatePreferences(@Nullable Bundle savedInstanceState, @Nullable String rootKey) {
        addPreferencesFromResource(R.xml.cache_management);
        mapping(getPreferenceScreen());

        Preference database = findPreference(KEY_DATABASE);
        if (database != null) {
            database.setOnPreferenceClickListener(preference -> {
                openDatabaseDetail();
                return true;
            });
        }

        Preference postCache = findPreference(KEY_DATABASE_POST);
        if (postCache != null) {
            postCache.setOnPreferenceClickListener(preference -> {
                showClearPostDialog();
                return true;
            });
        }

        Preference history = findPreference(KEY_HISTORY);
        if (history != null) {
            history.setOnPreferenceClickListener(preference -> {
                showClearHistoryDialog();
                return true;
            });
        }

        Preference image = findPreference(KEY_IMAGE);
        if (image != null) {
            image.setOnPreferenceClickListener(preference -> {
                showClearImageDialog();
                return true;
            });
        }

        Preference imageGallery = findPreference(KEY_IMAGE_GALLERY);
        if (imageGallery != null) {
            imageGallery.setOnPreferenceClickListener(preference -> {
                startActivity(new Intent(getActivity(), GlideCacheGalleryActivity.class));
                return true;
            });
        }

        EditTextPreference imageLimit = findPreference(KEY_IMAGE_LIMIT);
        if (imageLimit != null) {
            Context context = getContext();
            if (context != null) {
                imageLimit.setText(String.valueOf(GlideCacheConfig.getConfiguredLimitMb(context)));
            }
            imageLimit.setOnPreferenceChangeListener((preference, newValue) -> {
                String raw = String.valueOf(newValue).trim();
                int limitMb;
                try {
                    limitMb = Integer.parseInt(raw);
                } catch (NumberFormatException e) {
                    ToastUtils.error("请输入 50–2000 之间的整数");
                    return false;
                }
                if (limitMb < GlideCacheConfig.MIN_LIMIT_MB
                        || limitMb > GlideCacheConfig.MAX_LIMIT_MB) {
                    ToastUtils.error("请输入 50–2000 之间的整数");
                    return false;
                }
                Context currentContext = getContext();
                if (currentContext == null) {
                    return false;
                }
                GlideCacheConfig.setConfiguredLimitMb(currentContext, limitMb);
                // 先写入规范化后的值，避免前导零/空格影响下一次读取。
                imageLimit.setText(String.valueOf(limitMb));
                ToastUtils.info("已保存 Glide 磁盘上限 " + limitMb + " MB，重启应用后生效");
                if (mStatsLoaded) {
                    updateImageLimitSummary(mLastImageBytes);
                } else {
                    loadStats();
                }
                return true;
            });
        }

        Preference webView = findPreference(KEY_WEBVIEW);
        if (webView != null) {
            webView.setOnPreferenceClickListener(preference -> {
                showClearWebViewDialog();
                return true;
            });
        }

        Preference update = findPreference(KEY_UPDATE);
        if (update != null) {
            update.setOnPreferenceClickListener(preference -> {
                showClearUpdateDialog();
                return true;
            });
        }

        Preference legacy = findPreference(KEY_LEGACY);
        if (legacy != null) {
            legacy.setOnPreferenceClickListener(preference -> {
                showClearLegacyDialog();
                return true;
            });
        }

        Preference other = findPreference(KEY_OTHER);
        if (other != null) {
            other.setOnPreferenceClickListener(preference -> {
                showClearOtherDialog();
                return true;
            });
        }

        Preference board = findPreference(KEY_BOARD);
        if (board != null) {
            board.setOnPreferenceClickListener(preference -> {
                showClearBoardDialog();
                return true;
            });
        }
    }

    @Override
    public void onResume() {
        setTitle("缓存管理");
        loadStats();
        super.onResume();
    }

    private void openDatabaseDetail() {
        Intent intent = new Intent(getActivity(), LauncherSubActivity.class);
        intent.putExtra("fragment", SettingsDatabaseFragment.class.getName());
        intent.putExtra("title", "数据库详情");
        startActivity(intent);
    }

    private void showClearPostDialog() {
        AlertDialogFragment dialogFragment = AlertDialogFragment.create(
                "清理帖子数据",
                "将清空本地缓存库中的全部帖子数据：楼层正文（cache_post）、页信息（cache_page）、"
                        + "帖子列表与阅读进度（cache_topic），并压缩数据库文件。"
                        + "账号、收藏、版面列表不受影响；清理后「我的缓存」会变空，"
                        + "再次打开帖子会重新下载，清理前缓存的正文无法再离线查看。");
        dialogFragment.setPositiveClickListener((dialog, which) -> clearPostCache());
        dialogFragment.show(getParentFragmentManager(), "clear_post_cache");
    }

    private void showClearHistoryDialog() {
        AlertDialogFragment dialogFragment = AlertDialogFragment.create(
                "清理浏览历史",
                "将清空本机所有账号的浏览历史记录。帖子的缓存正文、阅读进度、收藏、账号与设置都不受影响；"
                        + "清理后「浏览历史」列表会变空，收藏夹与缓存管理里的帖子不会消失。");
        dialogFragment.setPositiveClickListener((dialog, which) -> clearHistory());
        dialogFragment.show(getParentFragmentManager(), "clear_history");
    }

    private void showClearImageDialog() {
        AlertDialogFragment dialogFragment = AlertDialogFragment.create(
                "清理图片缓存",
                "将清除帖子/回复头像、通知头像、抽屉/账号/资料头像、版面图标、图片查看器和保存原图使用的 Glide 磁盘缓存。"
                        + "清理后再次打开对应功能会从网络重新加载并显示。");
        dialogFragment.setPositiveClickListener((dialog, which) -> clearImageCaches());
        dialogFragment.show(getParentFragmentManager(), "clear_image_cache");
    }

    private void showClearWebViewDialog() {
        AlertDialogFragment dialogFragment = AlertDialogFragment.create(
                "清理 WebView 网页缓存",
                "将清理网页 HTTP、代码和 GPU 缓存。Cookie、Local Storage 和登录状态会保留，不会退出网页账号。");
        dialogFragment.setPositiveClickListener((dialog, which) -> clearWebViewCache());
        dialogFragment.show(getParentFragmentManager(), "clear_webview_cache");
    }

    private void showClearUpdateDialog() {
        AlertDialogFragment dialogFragment = AlertDialogFragment.create(
                "清理更新缓存",
                "将重置更新线路记忆、检查时间，并删除已下载的安装包。");
        dialogFragment.setPositiveClickListener((dialog, which) -> clearUpdateCache());
        dialogFragment.show(getParentFragmentManager(), "clear_update_cache");
    }

    private void showClearLegacyDialog() {
        AlertDialogFragment dialogFragment = AlertDialogFragment.create(
                "清理旧版网页内核缓存",
                "将删除旧版 awp / sogou 网页内核留下的缓存目录。当前版本不再使用它们，清理不影响浏览和登录。");
        dialogFragment.setPositiveClickListener((dialog, which) -> clearLegacyCache());
        dialogFragment.show(getParentFragmentManager(), "clear_legacy_cache");
    }

    private void showClearOtherDialog() {
        AlertDialogFragment dialogFragment = AlertDialogFragment.create(
                "清理其他临时文件",
                "将删除缓存目录中除图片、WebView 和更新包之外的全部临时文件，包括 ART 编译缓存；"
                        + "账号、设置和帖子数据库不受影响，编译缓存会在后续启动时自动重建。");
        dialogFragment.setPositiveClickListener((dialog, which) -> clearOtherCache());
        dialogFragment.show(getParentFragmentManager(), "clear_other_cache");
    }

    private void showClearBoardDialog() {
        AlertDialogFragment dialogFragment = AlertDialogFragment.create(
                "清理版面列表缓存",
                "将删除已下载的版面列表缓存并重置刷新时间，下次打开任意版面时会重新从服务器获取；"
                        + "版面收藏、账号和浏览历史不受影响。");
        dialogFragment.setPositiveClickListener((dialog, which) -> clearBoardCache());
        dialogFragment.show(getParentFragmentManager(), "clear_board_cache");
    }

    private void loadStats() {
        Context context = getContext();
        if (context == null) {
            return;
        }
        final int generation = ++mLoadGeneration;
        mStatsLoaded = false;
        setSummariesToLoading();
        final Context appContext = context.getApplicationContext();
        ThreadUtils.postOnSubThread(() -> {
            CacheStorageStats stats = CacheStorageRepository.INSTANCE.load(appContext);
            ThreadUtils.postOnMainThread(() -> {
                if (isAdded() && generation == mLoadGeneration) {
                    render(stats);
                }
            });
        });
    }

    private void setSummariesToLoading() {
        setSummary(KEY_TOTAL, "正在统计应用占用…");
        setSummary(KEY_DATABASE, "正在统计…");
        setSummary(KEY_DATABASE_POST, "正在统计…");
        setSummary(KEY_HISTORY, "正在统计…");
        setSummary(KEY_IMAGE, "正在统计…");
        setSummary(KEY_IMAGE_GALLERY, "正在统计…");
        setSummary(KEY_IMAGE_LIMIT, "正在读取…");
        setSummary(KEY_WEBVIEW, "正在统计…");
        setSummary(KEY_WEBVIEW_DATA, "正在统计…");
        setSummary(KEY_UPDATE, "当前线路：" + UpdateChecker.endpointLabel() + " · 正在统计…");
        setSummary(KEY_LEGACY, "正在统计…");
        setSummary(KEY_BOARD, "正在统计…");
        setSummary(KEY_OTHER, "正在统计…");
    }

    private void render(CacheStorageStats stats) {
        mStatsLoaded = true;
        mLastImageBytes = stats.getImageBytes();
        setSummary(KEY_TOTAL, "总计 " + format(stats.getAppTotalBytes())
                + "\n应用本体 " + format(stats.getAppCodeBytes())
                + " + 数据 " + format(stats.getAppDataBytes())
                + " · 其中缓存 " + format(stats.getTotalBytes()));
        setSummary(KEY_DATABASE, format(stats.getDatabaseBytes())
                + " · " + stats.getDatabaseCount() + " 个库"
                + " · " + stats.getTableCount() + " 张表"
                + " · 点击查看详情");
        setSummary(KEY_DATABASE_POST, "楼层 " + stats.getPostCacheRows() + " 行 · "
                + format(stats.getPostCacheBytes()) + " · 点击清理");
        setSummary(KEY_HISTORY, stats.getHistoryRows() + " 条 · 点击清理");
        setSummary(KEY_IMAGE, format(stats.getImageBytes()) + " · 点击清理");
        setSummary(KEY_IMAGE_GALLERY, "共 " + stats.getGlideFileCount() + " 张 · 点击查看");
        updateImageLimitSummary(stats.getImageBytes());
        setSummary(KEY_WEBVIEW, format(stats.getWebViewCacheBytes())
                + " · 网页缓存 · 点击清理");
        setSummary(KEY_WEBVIEW_DATA, format(stats.getWebViewDataBytes())
                + " · Cookie/登录信息及 Chromium 数据，保留");
        setSummary(KEY_UPDATE, format(stats.getUpdateBytes())
                + " · 当前线路：" + UpdateChecker.endpointLabel()
                + " · 点击清理");
        setSummary(KEY_LEGACY, format(stats.getLegacyBytes()) + " · 点击清理");
        setSummary(KEY_BOARD, format(stats.getBoardBytes()) + " · 版面列表 · 点击清理");
        setSummary(KEY_OTHER, format(stats.getOtherBytes()) + " · 点击清理");
    }

    private void updateImageLimitSummary(long imageBytes) {
        Context context = getContext();
        if (context == null) {
            return;
        }
        int configured = GlideCacheConfig.getConfiguredLimitMb(context);
        int applied = GlideCacheConfig.getAppliedLimitMb(context);
        String used = format(imageBytes);
        if (configured == applied) {
            setSummary(KEY_IMAGE_LIMIT, "当前上限 " + applied + " MB · 已用 " + used
                    + " · 点击修改");
        } else {
            setSummary(KEY_IMAGE_LIMIT, "本次启动 " + applied + " MB · 已用 " + used
                    + "\n已保存 " + configured + " MB · 重启后生效 · 点击修改");
        }
    }

    private void setSummary(String key, CharSequence summary) {
        Preference preference = findPreference(key);
        if (preference != null) {
            preference.setSummary(summary);
        }
    }

    private String format(long bytes) {
        return CacheStorageRepository.INSTANCE.formatBytes(bytes);
    }

    private void clearPostCache() {
        Context context = getContext();
        if (context == null) {
            return;
        }
        final Context appContext = context.getApplicationContext();
        ToastUtils.info("正在清理帖子数据…");
        ThreadUtils.postOnSubThread(() -> {
            boolean success = CacheStorageRepository.INSTANCE.clearPostCache(appContext);
            ThreadUtils.postOnMainThread(() -> {
                if (isAdded()) {
                    if (success) {
                        ToastUtils.success("帖子数据已清理");
                    } else {
                        ToastUtils.error("帖子数据清理失败，请稍后重试");
                    }
                    loadStats();
                }
            });
        });
    }

    private void clearHistory() {
        Context context = getContext();
        if (context == null) {
            return;
        }
        final Context appContext = context.getApplicationContext();
        ToastUtils.info("正在清理浏览历史…");
        ThreadUtils.postOnSubThread(() -> {
            boolean success = CacheStorageRepository.INSTANCE.clearTopicHistory(appContext);
            ThreadUtils.postOnMainThread(() -> {
                if (isAdded()) {
                    if (success) {
                        ToastUtils.success("浏览历史已清理");
                    } else {
                        ToastUtils.error("浏览历史清理失败，请稍后重试");
                    }
                    loadStats();
                }
            });
        });
    }

    private void clearImageCaches() {
        Context context = getContext();
        if (context == null) {
            return;
        }
        final Context appContext = context.getApplicationContext();
        // Glide 的 clearMemory 必须在主线程调用
        Glide.get(appContext).clearMemory();
        ToastUtils.info("正在清理图片缓存…");
        ThreadUtils.postOnSubThread(() -> {
            boolean success = CacheStorageRepository.INSTANCE.clearImageCaches(appContext);
            ThreadUtils.postOnMainThread(() -> {
                if (isAdded()) {
                    if (success) {
                        ToastUtils.success("图片缓存已清理");
                    } else {
                        ToastUtils.error("图片缓存清理失败，请稍后重试");
                    }
                    loadStats();
                }
            });
        });
    }

    private void clearWebViewCache() {
        Context context = getContext();
        if (context == null) {
            return;
        }
        final Context appContext = context.getApplicationContext();
        // API 36 的 WebView.clearCache 只保留实例方法；用临时实例清理共享网页缓存后立即销毁。
        WebView webView = new WebView(getActivity());
        try {
            webView.clearCache(true);
        } finally {
            webView.destroy();
        }
        ToastUtils.info("正在清理 WebView 网页缓存…");
        ThreadUtils.postOnSubThread(() -> {
            CacheStorageRepository.INSTANCE.clearWebViewCacheFiles(appContext);
            ThreadUtils.postOnMainThread(() -> {
                if (isAdded()) {
                    ToastUtils.success("WebView 网页缓存已清理，登录状态保留");
                    loadStats();
                }
            });
        });
    }

    private void clearLegacyCache() {
        Context context = getContext();
        if (context == null) {
            return;
        }
        final Context appContext = context.getApplicationContext();
        ThreadUtils.postOnSubThread(() -> {
            CacheStorageRepository.INSTANCE.clearLegacyCache(appContext);
            ThreadUtils.postOnMainThread(() -> {
                if (isAdded()) {
                    ToastUtils.success("旧版网页内核缓存已清理");
                    loadStats();
                }
            });
        });
    }

    private void clearBoardCache() {
        Context context = getContext();
        if (context == null) {
            return;
        }
        final Context appContext = context.getApplicationContext();
        ThreadUtils.postOnSubThread(() -> {
            CacheStorageRepository.INSTANCE.clearBoardListCache(appContext);
            ThreadUtils.postOnMainThread(() -> {
                if (isAdded()) {
                    ToastUtils.success("版面列表缓存已清理，下次打开版面会重新拉取");
                    loadStats();
                }
            });
        });
    }

    private void clearOtherCache() {
        Context context = getContext();
        if (context == null) {
            return;
        }
        final Context appContext = context.getApplicationContext();
        ThreadUtils.postOnSubThread(() -> {
            CacheStorageRepository.INSTANCE.clearOtherCache(appContext);
            ThreadUtils.postOnMainThread(() -> {
                if (isAdded()) {
                    ToastUtils.success("其他临时文件已清理");
                    loadStats();
                }
            });
        });
    }

    private void clearUpdateCache() {
        Context context = getContext();
        if (context == null) {
            return;
        }
        final Context appContext = context.getApplicationContext();
        ThreadUtils.postOnSubThread(() -> {
            CacheStorageRepository.INSTANCE.clearUpdateCache(appContext);
            ThreadUtils.postOnMainThread(() -> {
                if (isAdded()) {
                    ToastUtils.success("已清理更新缓存，线路记忆已重置");
                    loadStats();
                }
            });
        });
    }
}

