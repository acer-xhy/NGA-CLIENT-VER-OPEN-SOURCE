package sp.phone.ui.fragment;

import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.PopupMenu;
import android.widget.TextView;
import android.widget.Toast;

import androidx.recyclerview.widget.DividerItemDecoration;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import java.util.List;

import com.justwen.androidnga.base.router.Router;

import gov.anzong.androidnga.R;
import gov.anzong.androidnga.account.AccountDataScope;
import gov.anzong.androidnga.activity.BaseActivity;
import gov.anzong.androidnga.arouter.ARouterConstants;
import io.reactivex.annotations.NonNull;
import sp.phone.common.PhoneConfiguration;
import sp.phone.common.User;
import sp.phone.common.UserManagerImpl;
import com.client.androidnga.core.data.model.ThreadInfo;
import com.client.androidnga.core.data.model.ThreadPostInfo;

import sp.phone.mvp.contract.ArticleListContract;
import sp.phone.mvp.presenter.ArticleListPresenter;
import sp.phone.mvp.viewmodel.ArticleShareViewModel;
import sp.phone.param.ArticleListParam;
import sp.phone.param.ParamKey;
import sp.phone.rxjava.RxEvent;
import sp.phone.task.BookmarkTask;
import sp.phone.ui.adapter.ArticleListAdapter;
import sp.phone.ui.fragment.dialog.BaseDialogFragment;
import sp.phone.ui.fragment.dialog.PostCommentDialogFragment;
import sp.phone.util.ActivityUtils;
import sp.phone.util.FunctionUtils;
import gov.anzong.androidnga.base.util.ThreadUtils;
import gov.anzong.androidnga.common.util.NLog;
import gov.anzong.androidnga.db.cache.CacheDatabase;
import gov.anzong.androidnga.db.cache.PerfTrace;
import sp.phone.util.StringUtils;
import sp.phone.view.FloorScrollBar;
import sp.phone.view.RecyclerViewEx;

/*
 * MD 帖子详情每一页
 */
public class ArticleListFragment extends BaseMvpFragment<ArticleListPresenter> implements ArticleListContract.View {

    private static final String TAG = ArticleListFragment.class.getSimpleName();

    public RecyclerViewEx mListView;

    public View mLoadingView;

    public SwipeRefreshLayout mSwipeRefreshLayout;

    private ArticleListAdapter mArticleAdapter;

    /** 等正文首帧再撤 loading 的超时兜底，超过这个时间没等到就直接撤 */
    private static final long REVEAL_TIMEOUT_MS = 800;

    /** 待执行/已挂起的「首帧到了就撤 loading」任务，撤掉 loading 时要记得取消 */
    private Runnable mRevealOnFirstFrame;

    protected ArticleListParam mRequestParam;

    /** 当前页的数据，阅读进度与滚动条都要按楼层号定位 */
    private ThreadInfo mThreadInfo;

    private FloorScrollBar mScrollBar;

    /** 只有 ViewPager 当前显示的那一页才记录进度，避免后台页互相覆盖 */
    private boolean mActive;

    /** 刚恢复到上次位置、用户还没滚动过：此时不保存，免得覆盖掉原位置 */
    private boolean mRestoredUntouched;

    /** 拖动滚动条期间不保存，松手后再记一次 */
    private boolean mDragging;

    /** onCreateView 的起始时间戳，用来量「建 View 到 view 可用」这一段 */
    private long mTraceFrom;

    private final Runnable mSaveProgressRunnable = this::saveReadProgress;

    /** 楼层滚动条的数据源：把列表位置换成楼层号，气泡里显示「12/33」 */
    private final FloorScrollBar.Source mScrollSource = new FloorScrollBar.Source() {
        @Override
        public int floorAt(int position) {
            if (mThreadInfo == null) {
                return -1;
            }
            List<ThreadPostInfo> posts = mThreadInfo.postInfoList;
            if (position < 0 || position >= posts.size()) {
                return -1;
            }
            ThreadPostInfo row = posts.get(position);
            return row == null ? -1 : row.lou;
        }

        @Override
        public int lastFloor() {
            return mThreadInfo == null ? -1 : mThreadInfo.totalRows - 1;
        }

        @Override
        public void onDragStart() {
            mDragging = true;
            if (mListView != null) {
                mListView.removeCallbacks(mSaveProgressRunnable);
            }
        }

        @Override
        public void onDragEnd() {
            mDragging = false;
            saveReadProgress();
        }
    };

    private OnTopicMenuItemClickListener mMenuItemClickListener = new OnTopicMenuItemClickListener() {

        private ThreadPostInfo mThreadRowInfo;

        @Override
        public void setThreadRowInfo(ThreadPostInfo threadRowInfo) {
            mThreadRowInfo = threadRowInfo;
        }

        @Override
        public boolean onMenuItemClick(MenuItem item) {
            if (mPresenter == null) {
                return false;
            }

            if (isCacheMode() && isWriteAction(item.getItemId())) {
                ActivityUtils.showToast(ArticleListAdapter.CACHE_MODE_TIP);
                return true;
            }

            ThreadPostInfo row = mThreadRowInfo;
            if (row == null) {
                return false;
            }

            String pidStr = String.valueOf(row.pid);
            String tidStr = String.valueOf(row.tid);
            int tid = row.tid;

            int itemId = item.getItemId();
            if (itemId == R.id.menu_edit) {
                if (mThreadRowInfo.isComment) {
                    showToast(R.string.cannot_eidt_comment);
                } else {
                    Router.build(ARouterConstants.ACTIVITY_POST)
                            .withString(ParamKey.KEY_PID, pidStr)
                            .withString(ParamKey.KEY_TID, tidStr)
                            .withString("title", StringUtils.unEscapeHtml(row.subject))
                            .withString("action", "modify")
                            .withString("prefix", StringUtils.unEscapeHtml(StringUtils.removeBrTag(row.rawContent)))
                            // 用回帖那套请求码：ArticleTabFragment 收到 RESULT_OK 才会让当前页重取，
                            // 这边原来传的是 REQUEST_CODE_LOGIN，回来后没有任何一处处理，页面停在旧内容
                            .navigation(getActivity(), ActivityUtils.REQUEST_CODE_TOPIC_POST);
                }
            } else if (itemId == R.id.menu_post_comment) {
                mPresenter.postComment(mRequestParam, row);
            } else if (itemId == R.id.menu_report) {
                FunctionUtils.handleReport(row, mRequestParam.tid, getFragmentManager());
            } else if (itemId == R.id.menu_signature) {
                if (row.isAnonymous) {
                    ActivityUtils.showToast("这白痴匿名了,神马都看不到");
                } else {
                    FunctionUtils.Create_Signature_Dialog(row, getActivity(),
                            mListView);
                }
            } else if (itemId == R.id.menu_vote) {
                FunctionUtils.createVoteDialog(row, getActivity(), mListView, mToast);
            } else if (itemId == R.id.menu_ban_this_one) {
                mPresenter.banThisSB(row);
            } else if (itemId == R.id.menu_show_this_person_only) {
                if (row.authorId <= 0) {
                    // 匿名楼的 authorId 是 -1，按它过滤会把所有匿名用户混在一起
                    ActivityUtils.showToast("匿名楼层不支持只看此人");
                    return false;
                }
                Router.build(gov.anzong.androidnga.arouter.ARouterConstants.ACTIVITY_AUTHOR_ONLY)
                        .withInt(ParamKey.KEY_TID, tid)
                        .withInt(ParamKey.KEY_AUTHOR_ID, row.authorId)
                        .withString(ParamKey.KEY_TITLE, "只看 " + row.author)
                        .navigation();
            } else if (itemId == R.id.menu_support) {
                mPresenter.postSupportTask(tid, row.pid);
            } else if (itemId == R.id.menu_oppose) {
                mPresenter.postOpposeTask(tid, row.pid);
            } else if (itemId == R.id.menu_favorite) {
                BookmarkTask.execute(tidStr, pidStr);
            }
            return false;
        }
    };

    private View.OnClickListener mMenuTogglerListener = new View.OnClickListener() {

        @Override
        public void onClick(View view) {
            mMenuItemClickListener.setThreadRowInfo((ThreadPostInfo) view.getTag());
            int menuId;
            if (mRequestParam.pid == 0) {
                menuId = R.menu.article_list_context_menu;
            } else {
                menuId = R.menu.article_list_context_menu_with_tid;
            }
            PopupMenu popupMenu = new PopupMenu(getContext(), view);
            popupMenu.inflate(menuId);
            onPrepareOptionsMenu(popupMenu.getMenu(), (ThreadPostInfo) view.getTag());
            popupMenu.show();
            popupMenu.setOnMenuItemClickListener(mMenuItemClickListener);
        }

        private void onPrepareOptionsMenu(Menu menu, ThreadPostInfo row) {
            MenuItem item = menu.findItem(R.id.menu_ban_this_one);
            if (item != null) {
                item.setTitle(row.isBlocked ? R.string.cancel_ban_thisone : R.string.ban_thisone);
            }

            if (row.isComment) {
                item = menu.findItem(R.id.menu_post_comment);
                if (item != null) {
                    item.setVisible(false);
                }
                item = menu.findItem(R.id.menu_show_this_person_only);
                if (item != null) {
                    item.setVisible(false);
                }
            }

            item = menu.findItem(R.id.menu_vote);
            if (item != null && StringUtils.isEmpty(row.vote)) {
                item.setVisible(false);
            }

            item = menu.findItem(R.id.menu_edit);
            if (item != null) {
                User user = UserManagerImpl.getInstance().getActiveUser();
                if (user == null || !user.getUserId().equals(String.valueOf(row.authorId))) {
                    item.setVisible(false);
                }
            }
        }

    };

    private View.OnClickListener mSupportListener = new View.OnClickListener() {
        @Override
        public void onClick(View view) {
            if (isCacheMode()) {
                ActivityUtils.showToast(ArticleListAdapter.CACHE_MODE_TIP);
                return;
            }
            ThreadPostInfo row = (ThreadPostInfo) view.getTag();
            mPresenter.postSupportTask(row.tid, row.pid);
        }
    };

    private View.OnClickListener mOpposeListener = new View.OnClickListener() {
        @Override
        public void onClick(View view) {
            if (isCacheMode()) {
                ActivityUtils.showToast(ArticleListAdapter.CACHE_MODE_TIP);
                return;
            }
            ThreadPostInfo row = (ThreadPostInfo) view.getTag();
            mPresenter.postOpposeTask(row.tid, row.pid);
        }
    };

    @Override
    public void onCreate(Bundle savedInstanceState) {
        NLog.d(TAG, "onCreate");
        mRequestParam = getArguments().getParcelable(ParamKey.KEY_PARAM);
        registerRxBus();

        initData();
        super.onCreate(savedInstanceState);
    }

    private void initData() {
        ArticleShareViewModel viewModel = getActivityViewModelProvider().get(ArticleShareViewModel.class);
        viewModel.getRefreshPage().observe(this, page -> {
            if (page == mRequestParam.page) {
                loadPage();
            }
        });
    }

    @Override
    protected void accept(@NonNull RxEvent rxEvent) {
        if (rxEvent.what == RxEvent.EVENT_ARTICLE_GO_FLOOR
                && rxEvent.arg + 1 == mRequestParam.page) {
            // 事件只是「目标页已经在了，现在就试一次」的提醒；
            // 要跳到哪一楼写在 ArticleShareViewModel 里，见 applyLocateFloorIfReady
            applyLocateFloorIfReady();
        }
    }

    /**
     * 站内跳楼：把 ViewModel 里挂给这一页的目标楼层号落到列表上。
     *
     * 目标由 [ArticleTabFragment] 在切页前写进 ViewModel，这一页在数据真正填完后再来取，
     * 所以不需要「切页 → 等固定时间 → 再发事件」那一套：数据没到就先不消费，
     * 等 [setData] 填完列表自然会再来一次。取到就清掉，以后回到这一页不会重复跳。
     *
     * ViewModel 存的是**楼层号**，这里按 `row.lou` 查实际下标再滚：服务端每页固定 20 格、
     * 删楼不补位，下标和 lou 不是一回事（第 1 页缺 8 楼时，下标 8 对应的是 9 楼）。
     * 目标不存在（服务端缺格且本地也没缓存过）就提示一次、不移动，不静默钳到末条。
     *
     * 定位方式和阅读进度一致：紧接着 Adapter.setData() 设置首帧锚点，不 post，
     * 否则首帧先按 0 楼填一屏、滚动生效后再填一屏。
     */
    private void applyLocateFloorIfReady() {
        if (mRequestParam == null || mThreadInfo == null || mArticleAdapter == null || mListView == null) {
            return;
        }
        // 作者页的 lou 是「作者发言序号」，每页从 0 重排，按原帖 lou 定位会落到错误楼层
        if (isAuthorFiltered()) {
            return;
        }
        int count = mArticleAdapter.getItemCount();
        if (count <= 0) {
            return;
        }
        ArticleShareViewModel viewModel = getActivityViewModelProvider().get(ArticleShareViewModel.class);
        int targetLou = viewModel.consumeLocateFloor(mRequestParam.page);
        if (targetLou < 0) {
            return;
        }
        int target = indexOfFloor(mThreadInfo.postInfoList, targetLou);
        if (target < 0) {
            // 目标已经被取走，所以「提示一次」不需要额外标志位：下次不会再走到这里
            Toast.makeText(getContext(), R.string.locate_floor_missing, Toast.LENGTH_SHORT).show();
            return;
        }
        RecyclerView.LayoutManager layoutManager = mListView.getLayoutManager();
        if (layoutManager instanceof LinearLayoutManager) {
            ((LinearLayoutManager) layoutManager).scrollToPositionWithOffset(target, 0);
        }
    }

    /**
     * 在按 lou 升序排列的楼层列表里找目标楼，找不到返回 -1。
     *
     * 用二分而不是线性扫：一页虽然只有几十楼，但这个方法会在 setData 与 onResume
     * 两条路径上被调用，长帖里也不值得每次都从头扫一遍。
     * 找不到时不去「就近取一个」——定位到错误的楼层比不移动更伤体验。
     */
    static int indexOfFloor(List<ThreadPostInfo> rows, int lou) {
        if (rows == null || rows.isEmpty()) {
            return -1;
        }
        int lo = 0;
        int hi = rows.size() - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            ThreadPostInfo row = rows.get(mid);
            if (row == null) {
                return -1;
            }
            if (row.lou == lou) {
                return mid;
            }
            if (row.lou < lou) {
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return -1;
    }

    @Override
    protected ArticleListPresenter onCreatePresenter() {
        return new ArticleListPresenter(mRequestParam);
    }


    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        mTraceFrom = PerfTrace.INSTANCE.now();
        PerfTrace.INSTANCE.mark("view.create.begin", traceTid(), tracePage(),
                "inst=" + System.identityHashCode(this));
        return inflater.inflate(R.layout.fragment_article_list, container, false);
    }

    private int traceTid() {
        return mRequestParam == null ? 0 : mRequestParam.tid;
    }

    private int tracePage() {
        return mRequestParam == null ? 0 : mRequestParam.page;
    }

    @Override
    public void onViewCreated(View view, Bundle savedInstanceState) {
        mListView = view.findViewById(R.id.list);
        mLoadingView = view.findViewById(R.id.loading_view);
        mSwipeRefreshLayout = view.findViewById(R.id.swipe_refresh);
        ((BaseActivity) getActivity()).setupToolbar();
        mArticleAdapter = new ArticleListAdapter(getContext(),getActivity().getSupportFragmentManager());
        mArticleAdapter.setReadOnly(isCacheMode());
        mArticleAdapter.setSupportListener(mSupportListener);
        mArticleAdapter.setOpposeListener(mOpposeListener);
        mArticleAdapter.setMenuTogglerListener(mMenuTogglerListener);
        mListView.setLayoutManager(new LinearLayoutManager(getContext()));
        mListView.setItemViewCacheSize(20);
        mListView.setAdapter(mArticleAdapter);
        mListView.setEmptyView(view.findViewById(R.id.empty_view));
        if (PhoneConfiguration.getInstance().useSolidColorBackground()) {
            mListView.addItemDecoration(new DividerItemDecoration(view.getContext(), DividerItemDecoration.VERTICAL));
        }

        TextView sayingView = (TextView) mLoadingView.findViewById(R.id.saying);
        sayingView.setText(ActivityUtils.getSaying());

        mSwipeRefreshLayout.setOnRefreshListener(new SwipeRefreshLayout.OnRefreshListener() {
            @Override
            public void onRefresh() {
                loadPage();
            }
        });

        mListView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(RecyclerView recyclerView, int dx, int dy) {
                if (dy != 0) {
                    // 用户真的滚动了，之后才允许覆盖阅读进度
                    mRestoredUntouched = false;
                }
            }

            @Override
            public void onScrollStateChanged(RecyclerView recyclerView, int newState) {
                mListView.removeCallbacks(mSaveProgressRunnable);
                if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                    // 停手 300ms 再写，避免滚动过程中每帧一次库操作
                    mListView.postDelayed(mSaveProgressRunnable, 300);
                }
            }
        });
        // 只看某人/只看楼主时页内只有该作者的楼，楼层号不连续，按整帖比例拖会跳错，先不挂
        if (!isAuthorFiltered()) {
            ViewGroup listParent = (ViewGroup) mListView.getParent();
            mScrollBar = FloorScrollBar.attach(listParent, mListView, mScrollSource);
        }
        super.onViewCreated(view, savedInstanceState);
        if (mTraceFrom != 0) {
            PerfTrace.INSTANCE.markSince("view.created", mTraceFrom, traceTid(), tracePage(),
                    "inst=" + System.identityHashCode(this));
        }
    }

    public void loadPage() {
        mPresenter.loadPage(mRequestParam);
    }

    /**
     * 横滑预加载入口：ViewPager 里快要露出来的那一页，提前把缓存和网络都拉起来。
     * 只在该页 view 已经建好时调用（相邻页默认已建），避免拿不到 View 时 setData 空指针。
     */
    public void preloadPage() {
        if (!isAdded() || getView() == null || mPresenter == null) {
            return;
        }
        mPresenter.preload();
    }

    /** 这一页对应的页码，给 ViewPager 预热时按页号找人用 */
    public int getPage() {
        return mRequestParam == null ? 0 : mRequestParam.page;
    }

    /**
     * 进帖第一次加载的配额：只有从列表点进来后第一个 resume 的当前页能拿到。
     * 拿到 true 的那一页缓存和网络一起走，不吃「缓存一分钟内不发请求」的闸门。
     */
    public boolean consumeEnterLoad() {
        if (getActivity() == null) {
            return false;
        }
        return getActivityViewModelProvider().get(ArticleShareViewModel.class).consumeEnterLoad();
    }

    /** 当前是不是从「我的缓存」进来的只读浏览 */
    private boolean isCacheMode() {
        return mRequestParam != null && mRequestParam.loadCache;
    }

    /** 只看某人 / 只看楼主：请求按 authorid 过滤，本地页数不能按整帖 totalRows 算 */
    private boolean isAuthorFiltered() {
        return mRequestParam != null && mRequestParam.authorId != 0;
    }

    /** 会改到原帖数据的操作：缓存模式下统一拦下，只读的菜单项（签名、只看此人）照常可用 */
    private boolean isWriteAction(int itemId) {
        return itemId == R.id.menu_edit
                || itemId == R.id.menu_post_comment
                || itemId == R.id.menu_report
                || itemId == R.id.menu_vote
                || itemId == R.id.menu_favorite
                || itemId == R.id.menu_ban_this_one
                || itemId == R.id.menu_support
                || itemId == R.id.menu_oppose;
    }

    @Override
    public void setData(ThreadInfo data) {
        PerfTrace.INSTANCE.mark("setData.begin", mRequestParam.tid, mRequestParam.page, "");
        ArticleShareViewModel viewModel = getActivityViewModelProvider().get(ArticleShareViewModel.class);
        if (data != null) {
            if (data.pageInfo != null) {
                // JSON 解析写的是 pageInfo.authorid 字段，网页解析写的是 authorId 属性，两个都看
                int threadAuthorId = data.pageInfo.authorid;
                if (threadAuthorId == 0) {
                    threadAuthorId = data.pageInfo.getAuthorId();
                }
                if (threadAuthorId != 0) {
                    viewModel.setThreadAuthorId(threadAuthorId);
                } else if (!data.postInfoList.isEmpty()
                        && data.postInfoList.get(0) != null && data.postInfoList.get(0).lou == 0) {
                    // 页级信息没带作者 id 时，用主楼作者兜底
                    viewModel.setThreadAuthorId(data.postInfoList.get(0).authorId);
                }
            }
            if (isAuthorFiltered()) {
                // 作者视图的服务端 lou 是「作者发言序号」，每页都从 0 重新开始；
                // 这里按全局顺序重排成 (page-1)*20+i，和 NGA 网页作者页的连续楼层号一致
                int base = (mRequestParam.page - 1) * 20;
                for (int i = 0; i < data.postInfoList.size(); i++) {
                    data.postInfoList.get(i).lou = base + i;
                }
            }
            if (getActivity() != null) {
                // 作者视图是作者发言数，普通视图是整帖回复数，都用于按 20 条/页算总页数
                viewModel.setReplyCount(data.totalRows);
            }
        }
        if (data != null && data.pageInfo != null && getActivity() != null && mRequestParam.title == null) {
            getActivity().setTitle(data.pageInfo.getSubject());
        }

        mThreadInfo = data;
        if (mLoadingView != null && mLoadingView.isShown()) {
            // 缓存先上屏时先别撤 loading：等第一屏正文真正画出内容再撤。
            // 正文有两条渲染路径：原生楼层靠 NgaAstPostView 的首次绘制回调，
            // WebView 楼层靠 onPageCommitVisible，两条都会经过 Adapter 转到这个回调上。
            // 直接撤遮罩的话，楼层骨架已经在、正文还空着，内容随后突然填上——就是"闪一下"。
            mRevealOnFirstFrame = () -> {
                PerfTrace.INSTANCE.mark("first.frame", mRequestParam.tid, mRequestParam.page,
                        "shown=" + (mLoadingView != null && mLoadingView.isShown()));
                if (mLoadingView != null && mLoadingView.isShown()) {
                    hideLoadingView();
                }
            };
            mArticleAdapter.setOnFirstContentReady(mRevealOnFirstFrame);
            // 兜底：整页纯文本（没有正文 View）、或回调始终没来，也不能一直转圈
            mListView.removeCallbacks(mRevealOnFirstFrame);
            mListView.postDelayed(mRevealOnFirstFrame, REVEAL_TIMEOUT_MS);
        }
        mArticleAdapter.setData(data);
        PerfTrace.INSTANCE.mark("setData.end", mRequestParam.tid, mRequestParam.page, "");
        restoreProgressIfNeeded();
        applyLocateFloorIfReady();
    }

    @Override
    public void onResume() {
        mActive = true;
        PerfTrace.INSTANCE.mark("frag.resume", traceTid(), tracePage(),
                "inst=" + System.identityHashCode(this));
        super.onResume();
        // 目标页早就有数据（比如跳同一页、或切走再切回来）时不会再有 setData，
        // 这里补一次消费；数据没到就什么都不做，等 setData。
        applyLocateFloorIfReady();
    }

    @Override
    public void onPause() {
        saveReadProgress();
        mActive = false;
        super.onPause();
    }

    @Override
    public void onDestroyView() {
        PerfTrace.INSTANCE.mark("view.destroy", traceTid(), tracePage(),
                "inst=" + System.identityHashCode(this));
        mScrollBar = null;
        mThreadInfo = null;
        super.onDestroyView();
    }

    /** 打开帖子时回到上次停留的楼层；只由页码匹配的那一页消费一次 */
    private void restoreProgressIfNeeded() {
        if (mRequestParam == null || mThreadInfo == null || mThreadInfo.postInfoList.isEmpty()) {
            return;
        }
        // 只看某人/只看楼主的页和正常页不是同一套页码，恢复过去会落到错误位置
        if (isAuthorFiltered()) {
            return;
        }
        ArticleShareViewModel viewModel = getActivityViewModelProvider().get(ArticleShareViewModel.class);
        int index = viewModel.consumeRestoreIndex(mRequestParam.page);
        if (index < 0) {
            return;
        }
        final int target = Math.min(index, mThreadInfo.postInfoList.size() - 1);
        mRestoredUntouched = true;
        if (mListView == null) {
            return;
        }
        // 不能 post：post 的 Runnable 排在本次 traversal 之后执行，
        // 首帧会从 0 楼先填一屏，滚动生效后再填一屏，同一屏白填一遍（实测多 15~20ms）。
        // 这里紧接着 Adapter.setData() 调用，notify 已经发出且尚未 layout，
        // 直接设置 pending scroll position 即可作为首帧锚点；顺序不能反过来，
        // 若在 setData 之前设置，pending 会被随后的 notify 布局消耗掉，恢复失效。
        RecyclerView.LayoutManager layoutManager = mListView.getLayoutManager();
        if (layoutManager instanceof LinearLayoutManager) {
            ((LinearLayoutManager) layoutManager).scrollToPositionWithOffset(target, 0);
        }
    }

    /**
     * 记录阅读进度：页码 + 页内第一个可见条目 + 最后看到的楼层 + 当时总楼数。
     * 只记录纯浏览（tid 打开、非 pid/author/searchPost 定位），避免把别人的帖子写乱。
     */
    private void saveReadProgress() {
        if (!mActive || mDragging || mRestoredUntouched) {
            return;
        }
        if (mRequestParam == null || mRequestParam.tid == 0 || mRequestParam.pid != 0
                || mRequestParam.authorId != 0 || mRequestParam.searchPost != 0) {
            return;
        }
        if (mThreadInfo == null || mThreadInfo.postInfoList.isEmpty() || mListView == null) {
            return;
        }
        LinearLayoutManager lm = (LinearLayoutManager) mListView.getLayoutManager();
        if (lm == null) {
            return;
        }
        int size = mThreadInfo.postInfoList.size();
        int first = lm.findFirstVisibleItemPosition();
        if (first < 0 || first >= size) {
            return;
        }
        int last = lm.findLastVisibleItemPosition();
        if (last < first || last >= size) {
            last = first;
        }
        ThreadPostInfo row = mThreadInfo.postInfoList.get(last);
        if (row == null) {
            return;
        }
        String subject = mRequestParam.title;
        if (subject == null && mThreadInfo.pageInfo != null) {
            subject = mThreadInfo.pageInfo.getSubject();
        }
        final int tid = mRequestParam.tid;
        final int page = mRequestParam.page;
        final int floor = row.lou;
        final int rows = mThreadInfo.totalRows;
        final String readSubject = subject;
        ThreadUtils.postOnSubThread(() -> CacheDatabase.getInstance().cacheDao()
                .saveReadProgress(AccountDataScope.INSTANCE.currentUid(),
                        tid, page, first, floor, rows, readSubject, System.currentTimeMillis()));
    }

    @Override
    public void startPostActivity(Intent intent) {
        if (!StringUtils.isEmpty(UserManagerImpl.getInstance().getUserName())) {// 登入了才能发
            intent.setClass(getActivity(), PhoneConfiguration.getInstance().postActivityClass);
        } else {
            ActivityUtils.startLoginActivity(getActivity());
        }
        startActivityForResult(intent, ActivityUtils.REQUEST_CODE_TOPIC_POST);
    }

    @Override
    public void showPostCommentDialog(String prefix, Bundle bundle) {
        BaseDialogFragment df = new PostCommentDialogFragment();
        df.setArguments(bundle);
        df.show(getActivity().getSupportFragmentManager());
    }

    @Override
    public void onLikeResult(int pid, int userValue, String message) {
        mArticleAdapter.updateScore(pid, userValue, message);
    }


    @Override
    public void setRefreshing(boolean refreshing) {
        if (mSwipeRefreshLayout.isShown()) {
            mSwipeRefreshLayout.setRefreshing(refreshing);
        }
    }

    @Override
    public boolean isRefreshing() {
        return mSwipeRefreshLayout.isShown() ? mSwipeRefreshLayout.isRefreshing() : mLoadingView.isShown();
    }

    @Override
    public void hideLoadingView() {
        mLoadingView.setVisibility(View.GONE);
        mSwipeRefreshLayout.setVisibility(View.VISIBLE);
        if (mRevealOnFirstFrame != null) {
            mListView.removeCallbacks(mRevealOnFirstFrame);
            mRevealOnFirstFrame = null;
        }
        if (mArticleAdapter != null) {
            mArticleAdapter.setOnFirstContentReady(null);
        }
    }

    interface OnTopicMenuItemClickListener extends PopupMenu.OnMenuItemClickListener {

        void setThreadRowInfo(ThreadPostInfo threadRowInfo);

    }


}
