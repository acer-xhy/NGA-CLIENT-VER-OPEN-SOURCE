package gov.anzong.androidnga.activity;

import android.content.Intent;
import android.os.Bundle;

import sp.phone.param.ArticleListParam;
import sp.phone.param.ParamKey;

/**
 * 只看某人 / 只看楼主：独立页面，完全走网络数据，不读不写帖子缓存库。
 * 复用 {@link ArticleListActivity} 的详情页骨架，靠 authorId 走服务端过滤。
 */
public class AuthorOnlyActivity extends ArticleListActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        Intent intent = getIntent();
        Bundle extras = intent.getExtras();
        ArticleListParam existing = extras == null ? null : extras.getParcelable(ParamKey.KEY_PARAM);
        int authorId = existing != null
                ? existing.authorId
                : (extras == null ? 0 : extras.getInt(ParamKey.KEY_AUTHOR_ID, 0));
        if (extras != null && existing == null) {
            ArticleListParam param = new ArticleListParam();
            param.tid = extras.getInt(ParamKey.KEY_TID, 0);
            param.authorId = authorId;
            param.page = 1;
            String title = extras.getString(ParamKey.KEY_TITLE);
            param.title = title != null ? title : "只看某人";
            Bundle paramBundle = new Bundle();
            paramBundle.putParcelable(ParamKey.KEY_PARAM, param);
            intent.putExtras(paramBundle);
        }
        super.onCreate(savedInstanceState);
        if (authorId == 0) {
            finish();
        }
    }
}
