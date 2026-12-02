package sp.phone.common;

import android.content.Context;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;

import com.alibaba.fastjson2.JSON;
import com.client.androidnga.core.data.model.ThreadPageInfo;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import gov.anzong.androidnga.account.AccountDataScope;
import gov.anzong.androidnga.base.util.ContextUtils;
import gov.anzong.androidnga.base.util.ThreadUtils;
import gov.anzong.androidnga.common.PreferenceKey;
import gov.anzong.androidnga.db.cache.CacheDatabase;
import gov.anzong.androidnga.db.cache.TopicHistoryDao;
import gov.anzong.androidnga.db.cache.TopicHistoryEntity;

/**
 * 浏览历史：存在缓存库的 topic_history 表里，按账号隔离，不限条数。
 *
 * 与老实现的区别：以前是整个列表序列化成 JSON 塞进 SharedPreferences，只留最近 40 条，
 * 超出就丢最旧的一条；现在每条一行，清理只由用户主动触发（历史页的「删除全部」，
 * 或缓存管理里的整库清理），不再偷偷截断。
 *
 * 所有权与线程：所有读库、写库都丢到后台线程，主线程只拿回调；
 * 本类不缓存列表快照，页面上要显示什么就现读现给，避免「删了但内存里还在」。
 *
 * 老数据迁移：SharedPreferences 里的 {@link PreferenceKey#KEY_TOPIC_HISTORY}（含老版本的全局键）
 * 在第一次读库时搬进表里，搬完立刻删键——不删的话用户清空历史后又会把旧数据灌回来。
 * 迁移不放在 Room 的 Migration 里，因为那里只拿得到 SupportSQLiteDatabase，读不了 SharedPreferences。
 */
public class TopicHistoryManager {

    /** 老 SP 数据的排序基准：压到一天前，保证它们排在新产生的浏览记录之后 */
    private static final long LEGACY_TIME_BASE_OFFSET = 86_400_000L;

    /**
     * 历史的所有读写都走这一个线程，串行执行。
     *
     * 不能用 ThreadUtils 的并发池：「清空全部」和「老的 SP 迁移」同时跑时，
     * 迁移线程可能读到还没被删的 SP，等清空线程删完库之后再把它插回去，
     * 表现就是「清空了，过一会儿历史又冒出来」。串行之后这个窗口不存在。
     */
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "topic-history");
        thread.setPriority(Thread.MIN_PRIORITY);
        return thread;
    });

    public interface LoadCallback {

        void onLoaded(List<ThreadPageInfo> history);
    }

    private final Context mContext;

    private static class SingleTonHolder {

        private static TopicHistoryManager sInstance = new TopicHistoryManager();
    }

    public static TopicHistoryManager getInstance() {
        return SingleTonHolder.sInstance;
    }

    private TopicHistoryManager() {
        mContext = ContextUtils.getContext();
    }

    /**
     * 读当前账号的历史，最近访问在前。回调在主线程。
     * 页面每次进来都调一次，不要假设两次调用之间列表没变。
     */
    public void loadHistory(LoadCallback callback) {
        WORKER.execute(() -> {
            final List<ThreadPageInfo> history;
            try {
                history = loadFromDatabase();
            } catch (Throwable e) {
                // 库还没初始化或迁移失败时按空列表处理，不能让历史页直接崩
                ThreadUtils.postOnMainThread(() -> {
                    if (callback != null) {
                        callback.onLoaded(new ArrayList<>());
                    }
                });
                return;
            }
            ThreadUtils.postOnMainThread(() -> {
                if (callback != null) {
                    callback.onLoaded(history);
                }
            });
        });
    }

    /** 记录一次浏览：同 tid 覆盖整行并刷新时间，等于把它提到列表最前 */
    public void addTopicHistory(ThreadPageInfo topic) {
        if (topic == null || topic.getTid() == 0) {
            return;
        }
        final String uid = AccountDataScope.INSTANCE.currentUid();
        final TopicHistoryEntity entry = toEntity(uid, topic, System.currentTimeMillis());
        WORKER.execute(() -> {
            TopicHistoryDao dao = CacheDatabase.getInstance().topicHistoryDao();
            // 先搬老数据再写这一条：迁移用 IGNORE，不会覆盖刚产生的访问时间
            migratePreferencesIfNeeded(uid, dao);
            dao.upsertHistory(Collections.singletonList(entry));
        });
    }

    public void removeTopicHistory(int tid) {
        if (tid == 0) {
            return;
        }
        final String uid = AccountDataScope.INSTANCE.currentUid();
        WORKER.execute(() ->
                CacheDatabase.getInstance().topicHistoryDao().deleteHistory(uid, tid));
    }

    /**
     * 清空当前账号的历史，回调在主线程。
     * 只清当前账号：历史页显示的就是这个账号的列表，不应该顺手把别的账号也删了。
     * 设备级清理走缓存管理（CacheStorageRepository#clearTopicHistory）。
     */
    public void removeAllTopicHistory(Runnable onDone) {
        final String uid = AccountDataScope.INSTANCE.currentUid();
        WORKER.execute(() -> {
            // 顺手删掉还没迁移的 SP 记录，否则下次读库又会被灌回来
            clearLegacyPreferences(uid);
            CacheDatabase.getInstance().topicHistoryDao().clearHistory(uid);
            if (onDone != null) {
                ThreadUtils.postOnMainThread(onDone);
            }
        });
    }

    private List<ThreadPageInfo> loadFromDatabase() {
        String uid = AccountDataScope.INSTANCE.currentUid();
        TopicHistoryDao dao = CacheDatabase.getInstance().topicHistoryDao();
        List<TopicHistoryEntity> rows = dao.loadHistory(uid);
        if (migratePreferencesIfNeeded(uid, dao)) {
            rows = dao.loadHistory(uid);
        }
        List<ThreadPageInfo> history = new ArrayList<>(rows.size());
        for (TopicHistoryEntity row : rows) {
            history.add(toThreadPageInfo(row));
        }
        return history;
    }

    /**
     * 把 SharedPreferences 里的老历史搬进表里，返回是否真的写入过。
     *
     * 全局键先按账号作用域归位（只对「旧数据归属账号」执行一次），再读带账号后缀的那份。
     * 解析失败也删键：老数据已经坏了，留着只会在每次加载时反复尝试。
     */
    private boolean migratePreferencesIfNeeded(String uid, TopicHistoryDao dao) {
        String scopedKey = AccountDataScope.INSTANCE.scopedKeyFor(PreferenceKey.KEY_TOPIC_HISTORY, uid);
        AccountDataScope.INSTANCE.migrateLegacyStringKey(PreferenceKey.KEY_TOPIC_HISTORY, scopedKey);
        SharedPreferences preferences = PreferenceManager.getDefaultSharedPreferences(mContext);
        String raw = preferences.getString(scopedKey, null);
        if (raw == null) {
            return false;
        }
        List<ThreadPageInfo> parsed = null;
        try {
            parsed = JSON.parseArray(raw, ThreadPageInfo.class);
        } catch (Throwable ignored) {
            // 坏数据不阻塞升级，下面统一删键
        }
        preferences.edit().remove(scopedKey).commit();
        if (parsed == null || parsed.isEmpty()) {
            return false;
        }
        long base = System.currentTimeMillis() - LEGACY_TIME_BASE_OFFSET;
        List<TopicHistoryEntity> rows = new ArrayList<>(parsed.size());
        for (int i = 0; i < parsed.size(); i++) {
            ThreadPageInfo info = parsed.get(i);
            if (info == null || info.getTid() == 0) {
                continue;
            }
            rows.add(toEntity(uid, info, base - i));
        }
        if (rows.isEmpty()) {
            return false;
        }
        dao.insertHistoryIfAbsent(rows);
        return true;
    }

    private void clearLegacyPreferences(String uid) {
        SharedPreferences.Editor editor = PreferenceManager.getDefaultSharedPreferences(mContext)
                .edit()
                .remove(AccountDataScope.INSTANCE.scopedKeyFor(PreferenceKey.KEY_TOPIC_HISTORY, uid));
        // 全局键属于「旧数据归属账号」，不是那个账号时不能替别人删
        if (AccountDataScope.INSTANCE.isLegacyAccount()) {
            editor.remove(PreferenceKey.KEY_TOPIC_HISTORY);
        }
        editor.commit();
    }

    private static ThreadPageInfo toThreadPageInfo(TopicHistoryEntity row) {
        ThreadPageInfo info = new ThreadPageInfo();
        info.setTid(row.getTid());
        info.setSubject(row.getSubject());
        info.setAuthor(row.getAuthor());
        info.setAuthorId(row.getAuthorId());
        // 老字段 authorid 在 ThreadPageInfo 里是 public 字段（没有 getter/setter），
        // 和 authorId 是两份，界面读哪一份的都有，写回去保持一致
        info.authorid = row.getAuthorId();
        info.setFid(row.getFid());
        info.setReplies(row.getReplies());
        info.setLastPoster(row.getLastPoster());
        info.setPostDate(row.getPostDate());
        info.setBoard(row.getBoard());
        info.setTitleFont(row.getTitleFont());
        info.setType(row.getType());
        info.setTopicMisc(row.getTopicMisc());
        info.setPage(row.getPage());
        return info;
    }

    private static TopicHistoryEntity toEntity(String uid, ThreadPageInfo info, long visitedAt) {
        return new TopicHistoryEntity(
                uid,
                info.getTid(),
                info.getSubject(),
                info.getAuthor(),
                info.getAuthorId(),
                info.getFid(),
                info.getReplies(),
                info.getLastPoster(),
                info.getPostDate(),
                info.getBoard(),
                info.getTitleFont(),
                info.getType(),
                info.getTopicMisc(),
                info.getPage(),
                visitedAt
        );
    }
}
