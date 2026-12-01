package gov.anzong.androidnga.common.util;

import android.content.Context;
import android.content.SharedPreferences;

import gov.anzong.androidnga.base.util.ContextUtils;
import gov.anzong.androidnga.common.PreferenceKey;
import gov.anzong.androidnga.common.R;

/**
 * Created by Justwen on 2018/7/2.
 */
public class ForumUtils {

    /**
     * 域名表当前项数，与 {@code R.array.nga_domain} 保持一致。
     */
    private static final int DOMAIN_COUNT = 3;

    private static final String DEFAULT_DOMAIN_INDEX = "0";

    /**
     * 旧表是 5 项，删掉两个已停服的域名后下标整体前移：
     * <pre>
     * 0 bbs.ngacn.cc   （已停服）→ 0 bbs.nga.cn
     * 1 bbs.nga.cn              → 0 bbs.nga.cn
     * 2 nga.178.com             → 1 nga.178.com
     * 3 nga.donews.com （已停止解析）→ 0 bbs.nga.cn
     * 4 ngabbs.com              → 2 ngabbs.com
     * </pre>
     * 选中过已停服域名的用户回落到默认项，其余人保持原来的域名不变。
     */
    private static final int[] LEGACY_INDEX_MAP = {0, 0, 1, 0, 2};

    /**
     * 迁移只做一次：标记写入后，设置页保存的就是新表下标，不再参与换算。
     */
    private static final String KEY_DOMAIN_INDEX_MIGRATED = "nga_domain_index_migrated_v2";

    public static String getAvailableDomain() {
        Context context = ContextUtils.getContext();
        return context.getResources().getStringArray(R.array.nga_domain)[getDomainIndex()];
    }

    public static String getAvailableDomainNoHttp() {
        Context context = ContextUtils.getContext();
        return context.getResources().getStringArray(R.array.nga_domain_no_http)[getDomainIndex()];
    }

    /**
     * 取域名下标。老版本存的是 5 项表的下标，这里换算成新表下标并落盘；
     * 存量值非法或越界时回落到默认项，避免直接拿它去索引数组时越界。
     */
    private static int getDomainIndex() {
        Context context = ContextUtils.getContext();
        SharedPreferences sp = context.getSharedPreferences(PreferenceKey.PERFERENCE, Context.MODE_PRIVATE);
        if (!sp.contains(PreferenceKey.KEY_NGA_DOMAIN)) {
            // 从未设置过域名：直接用默认项，不能拿默认值当旧表下标去换算
            return Integer.parseInt(DEFAULT_DOMAIN_INDEX);
        }
        String raw = sp.getString(PreferenceKey.KEY_NGA_DOMAIN, DEFAULT_DOMAIN_INDEX);
        if (!sp.getBoolean(KEY_DOMAIN_INDEX_MIGRATED, false)) {
            int legacy = parseIndex(raw);
            int migrated = mapLegacyIndex(legacy);
            sp.edit()
                    .putString(PreferenceKey.KEY_NGA_DOMAIN, String.valueOf(migrated))
                    .putBoolean(KEY_DOMAIN_INDEX_MIGRATED, true)
                    .apply();
            return migrated;
        }
        int index = parseIndex(raw);
        return index < DOMAIN_COUNT ? index : 0;
    }

    /**
     * 旧表 5 项下标换算成新表 3 项下标。越界或负数一律回落到默认项。
     */
    static int mapLegacyIndex(int legacy) {
        return legacy >= 0 && legacy < LEGACY_INDEX_MAP.length ? LEGACY_INDEX_MAP[legacy] : 0;
    }

    private static int parseIndex(String raw) {
        try {
            return Math.max(Integer.parseInt(raw), 0);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /**
     * @param statusCode
     * @return 返回子板块是否被订阅
     */
    public static boolean isBoardSubscribed(int statusCode) {
        // 3,810 返回false
        return statusCode == 7 || statusCode == 558 || statusCode == 542 || statusCode == 2606 || statusCode == 2590
                || statusCode == 4654;
    }

}
