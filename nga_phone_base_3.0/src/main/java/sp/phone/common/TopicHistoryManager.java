package sp.phone.common;

import android.content.Context;
import android.preference.PreferenceManager;

import com.alibaba.fastjson2.JSON;

import java.util.ArrayList;
import java.util.List;

import gov.anzong.androidnga.account.AccountDataScope;
import gov.anzong.androidnga.base.util.ContextUtils;
import gov.anzong.androidnga.common.PreferenceKey;
import com.client.androidnga.core.data.model.ThreadPageInfo;

/**
 * Created by Justwen on 2018/1/17.
 *
 * 浏览历史按账号存。老版本的全局 key 只迁移给「升级那一刻的活动账号」，
 * 切号后第一次访问会自动重新加载对应账号的历史，不会继续显示上一个账号的列表。
 */

public class TopicHistoryManager {

    private final Context mContext;

    private List<ThreadPageInfo> mTopicList;

    private String mLoadedUid;

    private static final int MAX_HISTORY_TOPIC_COUNT = 40;

    private static class SingleTonHolder {

        private static TopicHistoryManager sInstance = new TopicHistoryManager();
    }

    public static TopicHistoryManager getInstance() {
        return SingleTonHolder.sInstance;
    }

    private TopicHistoryManager() {
        mContext = ContextUtils.getContext();
    }

    public void addTopicHistory(ThreadPageInfo topic) {
        List<ThreadPageInfo> list = ensureLoaded();
        if (list.contains(topic)) {
            list.remove(topic);
        } else if (list.size() >= MAX_HISTORY_TOPIC_COUNT) {
            list.remove(list.size() - 1);
        }
        list.add(0, topic);
        commit();
    }

    public void removeTopicHistory(ThreadPageInfo topic) {
        List<ThreadPageInfo> list = ensureLoaded();
        if (list.contains(topic)) {
            list.remove(topic);
            commit();
        }
    }

    public void removeTopicHistory(int index) {
        List<ThreadPageInfo> list = ensureLoaded();
        list.remove(index);
        commit();
    }

    public List<ThreadPageInfo> getTopicHistoryList() {
        return ensureLoaded();
    }

    public void removeAllTopicHistory() {
        ensureLoaded().clear();
        commit();
    }

    private List<ThreadPageInfo> ensureLoaded() {
        String uid = AccountDataScope.INSTANCE.currentUid();
        if (!uid.equals(mLoadedUid)) {
            mLoadedUid = uid;
            mTopicList = load(uid);
        }
        return mTopicList;
    }

    private List<ThreadPageInfo> load(String uid) {
        String scopedKey = AccountDataScope.INSTANCE.scopedKeyFor(PreferenceKey.KEY_TOPIC_HISTORY, uid);
        String topicStr = PreferenceManager.getDefaultSharedPreferences(mContext)
                .getString(scopedKey, null);
        if (topicStr == null && AccountDataScope.INSTANCE.isLegacyAccount()) {
            // 旧版本只有全局 key，升级后归给启动时的活动账号
            String legacy = PreferenceManager.getDefaultSharedPreferences(mContext)
                    .getString(PreferenceKey.KEY_TOPIC_HISTORY, null);
            if (legacy != null) {
                topicStr = legacy;
                PreferenceManager.getDefaultSharedPreferences(mContext)
                        .edit()
                        .putString(scopedKey, legacy)
                        .remove(PreferenceKey.KEY_TOPIC_HISTORY)
                        .apply();
            }
        }
        if (topicStr != null) {
            List<ThreadPageInfo> parsed = JSON.parseArray(topicStr, ThreadPageInfo.class);
            if (parsed != null) {
                return parsed;
            }
        }
        return new ArrayList<>();
    }

    private void commit() {
        String topicStr = JSON.toJSONString(mTopicList);
        // 用加载时的 uid，避免读完之后切号把旧账号的列表写进新账号
        boolean saved = PreferenceManager.getDefaultSharedPreferences(mContext)
                .edit()
                .putString(AccountDataScope.INSTANCE.scopedKeyFor(PreferenceKey.KEY_TOPIC_HISTORY, mLoadedUid), topicStr)
                .commit();
        if (!saved) {
            // 只有写入失败才回读旧本地数据，成功则直接信任当前列表对象。
            mTopicList = load(mLoadedUid);
        }
    }

}
