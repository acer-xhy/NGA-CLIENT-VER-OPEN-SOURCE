package gov.anzong.androidnga.activity;

import android.os.Bundle;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.viewpager.widget.ViewPager;

import java.util.ArrayList;
import java.util.List;

import gov.anzong.androidnga.R;
import gov.anzong.androidnga.account.AccountDataScope;
import gov.anzong.androidnga.base.util.ThreadUtils;
import gov.anzong.androidnga.base.util.ToastUtils;
import gov.anzong.androidnga.base.widget.TabLayoutEx;
import gov.anzong.androidnga.db.cache.CacheDatabase;
import gov.anzong.androidnga.db.cache.CachePageEntity;
import sp.phone.param.ArticleListParam;
import sp.phone.param.ParamKey;
import sp.phone.task.CacheSyncTask;
import sp.phone.task.TopicCacheTask;
import sp.phone.ui.adapter.ArticlePagerAdapter;

/**
 * @author yangyihang
 */
public class ArticleCacheActivity extends BaseActivity {

    private static final int MENU_VERIFY = 1;

    private static final int MENU_REFILL = 2;

    private ArticlePagerAdapter mPagerAdapter;

    private List<String> mCachePageList = new ArrayList<>();

    private ArticleListParam mRequestParam;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        setToolbarEnabled(true);
        mRequestParam = getIntent().getParcelableExtra(ParamKey.KEY_PARAM);
        if (mRequestParam == null) {
            finish();
            return;
        }
        setTitle(mRequestParam.title);
        super.onCreate(savedInstanceState);
        loadCachePageList(mRequestParam.tid);
        checkRemote();
    }

    /**
     * 进帖子先本地渲染（上面已经做了），再后台发 1 个请求问服务端「这帖变了没」。
     *
     * 只请求第 1 页，因为 __ROWS / lastmodify / lastpost / 页容量在同一帖任何一页返回都一样；
     * 检查阶段不动缓存数据，用户确认后才补页或核对。
     */
    /**
     * 顶部菜单放两个手动入口：
     * - 「核对已缓存页面」：逐页重新拉一遍，正文变更和删楼标记都在这一步产生
     * - 「补缓存缺页」：把本地没有的页、只存了半页的页补齐
     *
     * 自动检查只发 1 个请求、而且没有变化时不弹窗，所以得留个地方让用户主动发起。
     */
    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        menu.add(0, MENU_VERIFY, 0, R.string.menu_cache_verify);
        menu.add(0, MENU_REFILL, 1, R.string.menu_cache_refill);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        switch (item.getItemId()) {
            case MENU_VERIFY:
                startVerify();
                return true;
            case MENU_REFILL:
                startTopicCache();
                return true;
            default:
                return super.onOptionsItemSelected(item);
        }
    }

    private void checkRemote() {
        final int tid = mRequestParam.tid;
        CacheSyncTask.check(tid, new CacheSyncTask.Listener() {
            @Override
            public void onCheckResult(CacheSyncTask.CheckResult result) {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                handleCheckResult(result);
            }

            @Override
            public void onVerifyProgress(int page, int current, int total) {
            }

            @Override
            public void onVerifyFinished(CacheSyncTask.VerifyResult result) {
            }
        });
    }

    private void handleCheckResult(CacheSyncTask.CheckResult result) {
        switch (result.state) {
            case BASELINE:
            case UNCHANGED:
            case UNREACHABLE:
                // 没变化 / 网络不通都不打扰；网络失败不能当成「帖子没了」
                return;
            case GONE:
                new AlertDialog.Builder(this)
                        .setTitle("帖子已不存在")
                        .setMessage("服务端返回这个帖子已被删除或无权访问。本地缓存仍然保留，可以继续看已缓存的内容。")
                        .setPositiveButton("知道了", null)
                        .show();
                return;
            case NEW_ROWS:
                showUpdateDialog("有新楼层",
                        "服务端现在有 " + result.remoteRows + " 个楼层位置，本地缓存了 "
                                + result.localRows + " 楼。是否补缓存缺的部分？",
                        this::startTopicCache);
                return;
            case NEW_REPLY:
                showUpdateDialog("有新回复",
                        "帖子的最后回复时间变新了。是否核对已缓存的页面，看有没有楼层被改？",
                        this::startVerify);
                return;
            case MODIFIED:
                // 实测：同一个帖子不动它、连续进入三次，lastmodify 分别是 ...370 / ...394 / ...405，
                // 每次都涨且 lastpost 不变 —— 服务端很可能在每次访问时都会写一次帖子记录，
                // 所以 lastmodify 只能当「值得看一眼」的粗筛，不能直接弹「有修改」。
                // 第 1 页本地有数据时，以逐楼正文哈希为准：哈希没差异就不打扰。
                if (result.pageOneChecked && result.pageOneChanged == 0) {
                    return;
                }
                String extra;
                if (result.pageOneChecked) {
                    extra = "第 1 页里有 " + result.pageOneChanged + " 楼的正文和本地不一样。";
                } else {
                    extra = "本地没缓存第 1 页，看不出正文差异。";
                }
                showUpdateDialog("帖子可能有修改",
                        "帖子的最后修改时间变了。" + extra + "是否核对已缓存的页面？",
                        this::startVerify);
                return;
            default:
        }
    }

    private void showUpdateDialog(String title, String message, Runnable onConfirm) {
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton("立即更新", (dialog, which) -> onConfirm.run())
                .setNegativeButton("先看本地", null)
                .show();
    }

    /**
     * 补缓存：走已有的整帖缓存任务，只补缺页、末页只追加新楼层，已缓存的非末页不动。
     */
    private void startTopicCache() {
        TopicCacheTask.start(mRequestParam.tid, new TopicCacheTask.Listener() {
            @Override
            public void onPrepared(int cachedPages, int totalPages) {
                ToastUtils.show("开始补缓存，全帖共 " + totalPages + " 页");
            }

            @Override
            public void onProgress(int page, int cachedPages, int totalPages) {
                ToastUtils.show("已缓存第 " + page + " 页（" + cachedPages + "/" + totalPages + "）");
            }

            @Override
            public void onNeedConfirm(int totalPages, int totalRows, TopicCacheTask.ConfirmCallback callback) {
                if (totalRows <= TopicCacheTask.MAX_POSTS_FOR_CACHE) {
                    callback.confirm(true);
                    return;
                }
                new AlertDialog.Builder(ArticleCacheActivity.this)
                        .setTitle("帖子过大，不建议缓存")
                        .setMessage("本帖共 " + totalRows + " 楼（约 " + totalPages + " 页），逐页缓存耗时长、占用空间大。仍要继续吗？")
                        .setPositiveButton("继续", (d, w) -> callback.confirm(true))
                        .setNegativeButton("取消", (d, w) -> callback.confirm(false))
                        .setCancelable(false)
                        .show();
            }

            @Override
            public void onFinished(boolean cancelled, int cachedPages, String message) {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                ToastUtils.show(message);
                refreshCachePageList();
            }
        });
    }

    /**
     * 逐页核对：只核对本地存过的页，正文变更和删除标记在这一步产生；不会顺手把没缓存的页补上。
     */
    private void startVerify() {
        CacheSyncTask.verify(mRequestParam.tid, new CacheSyncTask.Listener() {
            @Override
            public void onCheckResult(CacheSyncTask.CheckResult result) {
            }

            @Override
            public void onVerifyProgress(int page, int current, int total) {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                ToastUtils.show("核对第 " + page + " 页（" + current + "/" + total + "）");
            }

            @Override
            public void onVerifyFinished(CacheSyncTask.VerifyResult result) {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                ToastUtils.show(result.message);
                refreshCachePageList();
            }
        });
    }

    private void initViews() {
        if (mCachePageList.isEmpty()) {
            ToastUtils.error("加载失败!");
            return;
        }

        if (mConfig.isShowBottomTab()) {
            setContentView(R.layout.fragment_article_tab_bottom);
        } else {
            setContentView(R.layout.fragment_article_tab);
        }

        mPagerAdapter = new ArticlePagerAdapter(getSupportFragmentManager(), mRequestParam);
        mPagerAdapter.setPageIndexList(mCachePageList);

        findViewById(R.id.fab_menu).setVisibility(View.GONE);
        ViewPager viewPager = findViewById(R.id.pager);
        viewPager.setAdapter(mPagerAdapter);

        TabLayoutEx tabLayout = findViewById(R.id.tabs);
        tabLayout.setUpWithViewPager(viewPager);
    }

    /**
     * 页码来自 cache_page 表，本身是整数、已按页升序，
     * 不再需要从文件名里截字符串再排序（旧实现按字典序，10 会排在 2 前面）。
     */
    private void loadCachePageList(int tid) {
        ThreadUtils.postOnSubThread(() -> {
            List<CachePageEntity> pages = CacheDatabase.getInstance().cacheDao()
                    .loadPages(AccountDataScope.INSTANCE.currentUid(), tid);
            List<String> pageIndexes = new ArrayList<>(pages.size());
            for (CachePageEntity page : pages) {
                pageIndexes.add(String.valueOf(page.getPage()));
            }
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                mCachePageList.clear();
                mCachePageList.addAll(pageIndexes);
                if (mPagerAdapter != null) {
                    // 补缓存 / 核对之后只更新页码列表，不重建整页视图，免得丢掉当前翻到的位置
                    mPagerAdapter.setPageIndexList(new ArrayList<>(mCachePageList));
                    mPagerAdapter.notifyDataSetChanged();
                } else {
                    initViews();
                }
            });
        });
    }

    /** 补缓存或核对完成后刷新可选页码 */
    private void refreshCachePageList() {
        if (mRequestParam == null) {
            return;
        }
        loadCachePageList(mRequestParam.tid);
    }


}
