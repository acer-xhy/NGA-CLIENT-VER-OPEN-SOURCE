package gov.anzong.androidnga.util;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.preference.PreferenceManager;

/**
 * Glide 磁盘缓存上限的持久化配置。
 *
 * <p>Glide 的磁盘缓存大小在初始化时传给 {@link com.bumptech.glide.load.engine.cache.InternalCacheDiskCacheFactory}，
 * 之后没有公开 API 可以热修改。因此这里把“用户希望的上限”和“本次进程实际生效的上限”分开保存：
 * 修改只写入希望值，下一次冷启动时由 {@code CustomGlideModule} 读取并应用。</p>
 */
public final class GlideCacheConfig {

    /** 用户在缓存管理页设置的上限，单位 MB，以字符串保存以兼容 EditTextPreference。 */
    public static final String KEY_LIMIT_MB = "glide_disk_cache_limit_mb";

    /** 当前进程实际生效的上限，单位 MB，由 CustomGlideModule 在初始化时写入。 */
    private static final String KEY_APPLIED_LIMIT_MB = "glide_disk_cache_limit_applied_mb";

    public static final int DEFAULT_LIMIT_MB = 250;

    public static final int MIN_LIMIT_MB = 50;

    public static final int MAX_LIMIT_MB = 2000;

    private GlideCacheConfig() {
    }

    public static int getConfiguredLimitMb(Context context) {
        SharedPreferences preferences = PreferenceManager.getDefaultSharedPreferences(
                context.getApplicationContext());
        String raw = preferences.getString(KEY_LIMIT_MB, String.valueOf(DEFAULT_LIMIT_MB));
        int value;
        try {
            value = Integer.parseInt(raw == null ? "" : raw.trim());
        } catch (NumberFormatException e) {
            value = DEFAULT_LIMIT_MB;
        }
        return clamp(value);
    }

    public static long getConfiguredLimitBytes(Context context) {
        return getConfiguredLimitMb(context) * 1024L * 1024L;
    }

    public static void setConfiguredLimitMb(Context context, int limitMb) {
        SharedPreferences preferences = PreferenceManager.getDefaultSharedPreferences(
                context.getApplicationContext());
        preferences.edit().putString(KEY_LIMIT_MB, String.valueOf(clamp(limitMb))).apply();
    }

    public static int getAppliedLimitMb(Context context) {
        SharedPreferences preferences = PreferenceManager.getDefaultSharedPreferences(
                context.getApplicationContext());
        return clamp(preferences.getInt(KEY_APPLIED_LIMIT_MB, getConfiguredLimitMb(context)));
    }

    public static void markAppliedLimitMb(Context context, int limitMb) {
        SharedPreferences preferences = PreferenceManager.getDefaultSharedPreferences(
                context.getApplicationContext());
        preferences.edit().putInt(KEY_APPLIED_LIMIT_MB, clamp(limitMb)).apply();
    }

    private static int clamp(int limitMb) {
        return Math.max(MIN_LIMIT_MB, Math.min(MAX_LIMIT_MB, limitMb));
    }
}
