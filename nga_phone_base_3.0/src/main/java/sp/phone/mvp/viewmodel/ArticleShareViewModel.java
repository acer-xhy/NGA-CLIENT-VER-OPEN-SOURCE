package sp.phone.mvp.viewmodel;

import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import java.util.HashMap;
import java.util.Map;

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

    /**
     * 站内跳楼：page（1 起）→ 目标**楼层号（lou）**。
     *
     * 这里存真实楼层号，不存页内下标：服务端每页固定 20 个楼层格、删楼不补位，
     * 「页内下标」和「lou」不是一回事（第 1 页缺 8 楼时，下标 8 对应的是 9 楼）。
     * 目标页在数据填完后按 `row.lou` 查实际下标再滚动，取走即清掉，不靠固定延迟。
     * 与 [mRestorePage] / [mRestoreIndex] 的区别：进度只有一个「打开时恢复」的目标，
     * 跳楼可能在目标页还没加载完时又被点第二次，所以按页各记一份，后一次覆盖前一次。
     */
    private final Map<Integer, Integer> mLocateFloors = new HashMap<>();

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

    /**
     * 请求某一页定位到指定楼层号（page 1 起）；同页后一次请求覆盖前一次。
     *
     * @param lou 真实楼层号，不是页内下标。消费端负责按它查下标，查不到就提示、不移动
     */
    public void requestLocateFloor(int page, int lou) {
        if (page <= 0 || lou < 0) {
            return;
        }
        mLocateFloors.put(page, lou);
    }

    /** 只有页码匹配才取走目标楼层号，取一次就清掉，避免以后回到这一页又跳一次；没有目标返回 -1 */
    public int consumeLocateFloor(int page) {
        Integer position = mLocateFloors.remove(page);
        return position == null ? -1 : position;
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
