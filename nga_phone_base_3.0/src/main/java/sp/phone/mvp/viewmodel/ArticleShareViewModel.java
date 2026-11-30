package sp.phone.mvp.viewmodel;

import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

/**
 * @author yangyihang
 */
public class ArticleShareViewModel extends ViewModel {

    private MutableLiveData<Integer> mReplyCount = new MutableLiveData<>();

    private MutableLiveData<Integer> mRefreshPage = new MutableLiveData<>();

    /** 打开帖子时要恢复的页码（1 起，0 表示没有进度） */
    private int mRestorePage = 0;

    /** 恢复时页内要定位的条目下标 */
    private int mRestoreIndex = 0;

    /** 楼主 id：从主楼数据里取，供「只看楼主」入口使用 */
    private int mThreadAuthorId;

    /**
     * 「从列表点进帖子」后还没做过首次加载。
     *
     * 这一页不吃「缓存一分钟内不请求网络」的闸门，缓存和网络一起走：
     * 用户点进来通常就是想看最新的，缓存再新也可能比线上少几条回复。
     * 只消费一次，后续翻页/预加载都按缓存年龄决定要不要请求。
     */
    private boolean mEnterLoadPending = true;

    public MutableLiveData<Integer> getReplyCount() {
        return mReplyCount;
    }

    public void setReplyCount(int replyCount) {
        mReplyCount.setValue(replyCount);
    }

    public MutableLiveData<Integer> getRefreshPage() {
        return mRefreshPage;
    }

    public void setRefreshPage(int refreshPage) {
        mRefreshPage.setValue(refreshPage);
    }

    public int getRestorePage() {
        return mRestorePage;
    }

    public int getThreadAuthorId() {
        return mThreadAuthorId;
    }

    public void setThreadAuthorId(int threadAuthorId) {
        mThreadAuthorId = threadAuthorId;
    }

    public void setRestoreProgress(int page, int index) {
        mRestorePage = page;
        mRestoreIndex = index;
    }

    /** 只有页码匹配的那一页消费一次，避免其他页重复定位、旋转后反复跳 */
    public int consumeRestoreIndex(int page) {
        if (mRestorePage != page) {
            return -1;
        }
        mRestorePage = 0;
        return mRestoreIndex;
    }

    /** 进帖后的第一次加载：只有第一个到达的当前页能拿到 true */
    public boolean consumeEnterLoad() {
        if (!mEnterLoadPending) {
            return false;
        }
        mEnterLoadPending = false;
        return true;
    }

}
