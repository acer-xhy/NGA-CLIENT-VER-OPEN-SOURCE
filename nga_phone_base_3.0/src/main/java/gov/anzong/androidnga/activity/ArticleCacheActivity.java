package gov.anzong.androidnga.activity;

import android.os.Bundle;
import android.view.View;

import androidx.annotation.Nullable;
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
import sp.phone.ui.adapter.ArticlePagerAdapter;

/**
 * @author yangyihang
 */
public class ArticleCacheActivity extends BaseActivity {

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
                initViews();
            });
        });
    }


}
