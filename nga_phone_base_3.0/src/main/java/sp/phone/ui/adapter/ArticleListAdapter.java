package sp.phone.ui.adapter;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.Html;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.fragment.app.FragmentManager;
import androidx.recyclerview.widget.RecyclerView;

import com.justwen.androidnga.base.router.Router;

import java.text.MessageFormat;
import java.util.List;

import gov.anzong.androidnga.R;
import gov.anzong.androidnga.arouter.ARouterConstants;
import gov.anzong.androidnga.base.util.ContextUtils;
import gov.anzong.androidnga.base.util.DeviceUtils;
import gov.anzong.androidnga.db.cache.ContentNormalizer;
import io.reactivex.Observable;
import io.reactivex.ObservableOnSubscribe;
import io.reactivex.android.schedulers.AndroidSchedulers;
import io.reactivex.schedulers.Schedulers;
import sp.phone.common.PhoneConfiguration;
import sp.phone.common.UserManagerImpl;

import com.client.androidnga.core.data.model.ClientModel;
import com.client.androidnga.core.data.model.ThreadInfo;
import com.client.androidnga.core.data.model.ThreadPostInfo;

import sp.phone.rxjava.BaseSubscriber;
import sp.phone.rxjava.RxUtils;
import sp.phone.theme.ThemeManager;
import sp.phone.ui.fragment.dialog.AvatarDialogFragment;
import sp.phone.ui.fragment.dialog.BaseDialogFragment;
import sp.phone.util.ActivityUtils;
import sp.phone.util.FunctionUtils;
import sp.phone.util.ImageUtils;
import sp.phone.util.LikeScoreUtils;
import sp.phone.util.StringUtils;
import sp.phone.view.webview.LocalWebView;

/**
 * 帖子详情列表Adapter
 */
public class ArticleListAdapter extends RecyclerView.Adapter<ArticleListAdapter.ArticleViewHolder> {

    private static final int VIEW_TYPE_WEB_VIEW = 0;

    private static final int VIEW_TYPE_NATIVE_VIEW = 1;

    /** 查看缓存帖子时不允许点赞、回复等写操作 */
    public static final String CACHE_MODE_TIP = "当前是查看缓存模式，不支持交互";

    private Context mContext;

    private boolean mReadOnly;

    private FragmentManager mFragmentManager;

    private ThreadInfo mData;

    private LayoutInflater mLayoutInflater;

    private ThemeManager mThemeManager = ThemeManager.getInstance();

    private LocalWebView[] mLocalWebViews = new LocalWebView[20];

    private View.OnClickListener mOnClientClickListener = new View.OnClickListener() {
        @Override
        public void onClick(View v) {

            ThreadPostInfo row = (ThreadPostInfo) v.getTag();
            ClientModel clientModel = row.clientModel;
            if (clientModel == null) {
                return;
            }
            String deviceInfo = "发送自" + clientModel.getModelName();
            ActivityUtils.showToast(deviceInfo);

        }
    };

    private View.OnClickListener mOnReplyClickListener = new View.OnClickListener() {

        private Intent getReplyIntent(ThreadPostInfo row) {
            ThreadPostInfo postInfo = row;
            Intent intent = new Intent();
            StringBuilder postPrefix = new StringBuilder();
            String mention = null;

            final String quote_regex = "\\[quote\\]([\\s\\S])*\\[/quote\\]";
            final String replay_regex = "\\[b\\]Reply to \\[pid=\\d+,\\d+,\\d+\\]Reply\\[/pid\\] Post by .+?\\[/b\\]";
            String content = row.rawContent;
            final String name = postInfo.author;
            final String uid = String.valueOf(postInfo.authorId);
            int page = (row.lou + 20) / 20;// 以楼数计算page
            content = content.replaceAll(quote_regex, "");
            content = content.replaceAll(replay_regex, "");
            final String postTime = row.postDate;
            final String tidStr = String.valueOf(postInfo.tid);
            content = FunctionUtils.checkContent(content);
            content = StringUtils.unEscapeHtml(content);
            if (postInfo.pid != 0 || row.lou == 0) {
                mention = name;
                postPrefix.append("[quote][pid=");
                postPrefix.append(postInfo.pid);
                postPrefix.append(',');
                postPrefix.append(tidStr);
                postPrefix.append(",");
                if (page > 0)
                    postPrefix.append(page);
                postPrefix.append("]");// Topic
                postPrefix.append("Reply");
                if (postInfo.isAnonymous) {// 是匿名的人
                    postPrefix.append("[/pid] [b]Post by [uid=");
                    postPrefix.append("-1");
                    postPrefix.append("]");
                    postPrefix.append(name);
                    postPrefix.append("[/uid][color=gray](");
                    postPrefix.append(row.lou);
                    postPrefix.append("楼)[/color] (");
                } else {
                    postPrefix.append("[/pid] [b]Post by [uid=");
                    postPrefix.append(uid);
                    postPrefix.append("]");
                    postPrefix.append(name);
                    postPrefix.append("[/uid] (");
                }
                postPrefix.append(postTime);
                postPrefix.append("):[/b]\n");
                postPrefix.append(content);
                postPrefix.append("[/quote]\n");
            }
            if (!StringUtils.isEmpty(mention))
                intent.putExtra("mention", mention);
            intent.putExtra("prefix",
                    StringUtils.removeBrTag(postPrefix.toString()));
            intent.putExtra("tid", tidStr);
            intent.putExtra("action", "reply");

            if (UserManagerImpl.getInstance().hasValidUser()) {// 登入了才能发
                intent.setClass(
                        ContextUtils.getContext(),
                        PhoneConfiguration.getInstance().postActivityClass);
            } else {
                ActivityUtils.startLoginActivity(mContext);
            }
            return intent;
        }

        @Override
        public void onClick(View view) {

            if (mReadOnly) {
                ActivityUtils.showToast(CACHE_MODE_TIP);
                return;
            }

            ThreadPostInfo row = (ThreadPostInfo) view.getTag();

            Observable.create((ObservableOnSubscribe<Intent>) emitter -> {
                emitter.onNext(getReplyIntent(row));
                emitter.onComplete();

            }).subscribeOn(Schedulers.io()).observeOn(AndroidSchedulers.mainThread()).subscribe(new BaseSubscriber<Intent>() {
                @Override
                public void onNext(@io.reactivex.annotations.NonNull Intent intent) {
                    try {
                        view.setEnabled(true);
                        ((Activity) view.getContext()).startActivityForResult(intent, ActivityUtils.REQUEST_CODE_TOPIC_POST);
                    } catch (Exception e) {
                        e.printStackTrace();
                    }
                    super.onNext(intent);
                }
            });
        }
    };

    private View.OnClickListener mOnProfileClickListener = new View.OnClickListener() {
        @Override
        public void onClick(View view) {
            ThreadPostInfo row = (ThreadPostInfo) view.getTag();

            if (row.isAnonymous) {
                ActivityUtils.showToast("这白痴匿名了,神马都看不到");
            } else if (row.author != null){
                Router.build(ARouterConstants.ACTIVITY_PROFILE)
                        .withString("mode", "uid")
                        .withString("uid", String.valueOf(row.authorId))
                        .navigation();
            }
        }
    };

    private View.OnClickListener mOnAvatarClickListener = new View.OnClickListener() {
        @Override
        public void onClick(View view) {
            ThreadPostInfo row = (ThreadPostInfo) view.getTag();
            if (row.isAnonymous) {
                ActivityUtils.showToast("这白痴匿名了,神马都看不到");
            } else {
                Bundle bundle = new Bundle();
                bundle.putString("name", row.author);
                bundle.putString("url", row.avatarUrl);
                BaseDialogFragment.show(mFragmentManager, bundle, AvatarDialogFragment.class);
                //FunctionUtils.Create_Avatar_Dialog(row, view.getContext(), null);
            }
        }
    };

    private View.OnClickListener mSupportListener;
    private View.OnClickListener mOpposeListener;
    private View.OnClickListener mMenuTogglerListener;

    private boolean mWifiConnected;

    public class ArticleViewHolder extends RecyclerView.ViewHolder {

        TextView nickNameTV;

        LocalWebView contentTV;

        FrameLayout contentContainer;

        TextView floorTv;

        TextView postTimeTv;

        ImageView supportBtn;

        ImageView opposeBtn;

        ImageView replyBtn;

        ImageView avatarIv;

        ImageView clientIv;

        TextView scoreTv;

        ImageView menuIv;

        FrameLayout avatarPanel;

        TextView detailTv;

        TextView contentTextView;

        /** 缓存状态标注：原数据 / 云端已删除 */
        TextView cacheStateTv;

        public ArticleViewHolder(View itemView) {
            super(itemView);
            nickNameTV = itemView.findViewById(R.id.tv_nickName);
            contentContainer = itemView.findViewById(R.id.wv_container);
            floorTv = itemView.findViewById(R.id.tv_floor);
            postTimeTv = itemView.findViewById(R.id.tv_post_time);
            supportBtn = itemView.findViewById(R.id.iv_support);
            opposeBtn = itemView.findViewById(R.id.iv_oppose);
            replyBtn = itemView.findViewById(R.id.iv_reply);
            avatarIv = itemView.findViewById(R.id.iv_avatar);
            clientIv = itemView.findViewById(R.id.iv_client);
            scoreTv = itemView.findViewById(R.id.tv_score);
            menuIv = itemView.findViewById(R.id.iv_more);
            avatarPanel = itemView.findViewById(R.id.fl_avatar);
            detailTv = itemView.findViewById(R.id.tv_detail);
            contentTextView = itemView.findViewById(R.id.tv_content);
            cacheStateTv = itemView.findViewById(R.id.tv_cache_state);
        }
    }

    public ArticleListAdapter(Context context, FragmentManager fm) {
        mContext = context;
        mFragmentManager = fm;
        mLayoutInflater = LayoutInflater.from(mContext);
        mWifiConnected = DeviceUtils.isWifiConnected(context);
    }

    public void setData(ThreadInfo data) {
        mData = data;
    }

    /**
     * 点赞/踩成功后刷新指定楼层的点赞数。
     * <p>
     * 服务端返回的“变化量”是操作人自身推荐状态（赞 +1 / 踩 -1 / 无 0）的变化，
     * 不等于楼层显示赞数的变化：例如“赞”切“踩”返回 -2，但赞数只应 -1。因此这里用
     * 操作前/后的自身状态差来算显示值的变化。
     *
     * @param pid       楼层 id
     * @param userValue 服务端返回的自身推荐状态变化量
     * @param message   服务端提示文案（“表示支持/表示反对/取消…”）
     */
    public void updateScore(int pid, int userValue, String message) {
        if (mData == null || mData.postInfoList == null) {
            return;
        }
        int delta = LikeScoreUtils.resolveScoreDelta(userValue, message);
        if (delta == 0) {
            return;
        }
        List<ThreadPostInfo> postInfoList = mData.postInfoList;
        for (int i = 0; i < postInfoList.size(); i++) {
            ThreadPostInfo postInfo = postInfoList.get(i);
            if (postInfo.pid == pid) {
                postInfo.score = Math.max(0, postInfo.score + delta);
                android.util.Log.i("LikeDiag", "adapter update pid=" + pid + " delta=" + delta + " userValue=" + userValue + " new=" + postInfo.score + " index=" + i);
                notifyItemChanged(i);
                return;
            }
        }
    }

    public void setSupportListener(View.OnClickListener listener) {
        mSupportListener = listener;
    }

    public void setOpposeListener(View.OnClickListener listener) {
        mOpposeListener = listener;
    }

    public void setMenuTogglerListener(View.OnClickListener menuTogglerListener) {
        mMenuTogglerListener = menuTogglerListener;
    }

    /** 缓存帖子以只读方式展示：回复等写操作一律拦下并提示 */
    public void setReadOnly(boolean readOnly) {
        mReadOnly = readOnly;
    }

    @Override
    public int getItemViewType(int position) {
        ThreadPostInfo row = mData.postInfoList.get(position);
        return TextUtils.isEmpty(row.formatHtml) ? VIEW_TYPE_NATIVE_VIEW : VIEW_TYPE_WEB_VIEW;
    }

    @Override
    public ArticleViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = mLayoutInflater.inflate(R.layout.fragment_article_list_item, parent, false);
        ArticleViewHolder viewHolder = new ArticleViewHolder(view);
        ViewGroup.LayoutParams lp = viewHolder.avatarIv.getLayoutParams();
        lp.width = lp.height = PhoneConfiguration.getInstance().getAvatarSize();
        if (viewType == VIEW_TYPE_WEB_VIEW) {
            viewHolder.contentTextView.setVisibility(View.GONE);
            // viewHolder.contentTV.setVisibility(View.VISIBLE);
        } else {
            viewHolder.contentTextView.setVisibility(View.VISIBLE);
            //  viewHolder.contentTV.setVisibility(View.GONE);
        }
        RxUtils.clicks(viewHolder.nickNameTV, mOnProfileClickListener);
        RxUtils.clicks(viewHolder.supportBtn, mSupportListener);
        RxUtils.clicks(viewHolder.opposeBtn, mOpposeListener);
        RxUtils.clicks(viewHolder.replyBtn, mOnReplyClickListener);
        RxUtils.clicks(viewHolder.clientIv, mOnClientClickListener);
        RxUtils.clicks(viewHolder.menuIv, mMenuTogglerListener);
        RxUtils.clicks(viewHolder.avatarPanel, mOnAvatarClickListener);
        viewHolder.contentTextView.setTextSize(TypedValue.COMPLEX_UNIT_SP, PhoneConfiguration.getInstance().getTopicContentSize());
        // viewHolder.contentTV.setTextSize(PhoneConfiguration.getInstance().getTopicContentSize());
        return viewHolder;
    }

    @Override
    public void onBindViewHolder(@NonNull final ArticleViewHolder holder, final int position) {

        final ThreadPostInfo row = mData.postInfoList.get(position);

        if (row == null) {
            return;
        }

        if (!PhoneConfiguration.getInstance().useSolidColorBackground()) {
            holder.itemView.setBackgroundResource(ThemeManager.getInstance().getBackgroundColor(position));
        }

        ThreadPostInfo postInfo = row;

        holder.supportBtn.setTag(row);
        holder.opposeBtn.setTag(row);
        holder.replyBtn.setTag(row);
        holder.nickNameTV.setTag(row);
        holder.menuIv.setTag(row);
        holder.avatarPanel.setTag(row);

        onBindAvatarView(holder.avatarIv, row);
        onBindDeviceType(holder.clientIv, row);
        onBindContentView(holder, row, position);

        int fgColor = mThemeManager.getAccentColor(mContext);
        FunctionUtils.handleNickName(postInfo, fgColor, holder.nickNameTV, mContext);

        holder.floorTv.setText(MessageFormat.format("[{0} 楼]", String.valueOf(row.lou)));
        holder.postTimeTv.setText(postInfo.postDate);
        holder.scoreTv.setText(MessageFormat.format("{0}", row.score));

        holder.detailTv.setText(String.format("级别：%s   威望：%s   发帖：%s", postInfo.memberGroup, postInfo.reputation, postInfo.postCount));
        bindCacheState(holder, row);

    }

    /**
     * 本地数据与云端不一致时在楼层下方标注：
     * - 云端改过这一楼：显示「原数据」，点开看改动前的正文
     * - 云端删了这一楼：显示「云端已删除」，本地内容保留、整行淡出
     */
    private void bindCacheState(ArticleViewHolder holder, ThreadPostInfo row) {
        holder.itemView.setAlpha(1f);
        if (row.remoteDeleted) {
            holder.cacheStateTv.setVisibility(View.VISIBLE);
            holder.cacheStateTv.setText("云端已删除（本地保留原楼层）");
            holder.cacheStateTv.setOnClickListener(null);
            holder.itemView.setAlpha(0.6f);
        } else if (hasRealEdit(row)) {
            holder.cacheStateTv.setVisibility(View.VISIBLE);
            holder.cacheStateTv.setText("原数据：此楼云端已修改，点击查看修改前的内容");
            holder.cacheStateTv.setOnClickListener(v -> showPreviousHtml(row));
        } else {
            holder.cacheStateTv.setVisibility(View.GONE);
            holder.cacheStateTv.setOnClickListener(null);
        }
    }

    /**
     * 只有「这一楼真的被改过」才标。
     *
     * 判据是 previousRawContent 与当前 rawContent 归一化后不同；不再看 previousHtml ——
     * 那个是 formatHtml 时代留下的快照，同一段正文换套渲染配置就不一样，实测 45 行里
     * 只有 3 行是真的改过，用它做判据会把大半个帖子标成「已修改」。
     */
    private boolean hasRealEdit(ThreadPostInfo row) {
        if (TextUtils.isEmpty(row.previousRawContent)) {
            return false;
        }
        String before = ContentNormalizer.INSTANCE.normalize(row.previousRawContent);
        String now = ContentNormalizer.INSTANCE.normalize(row.rawContent);
        if (before == null || now == null) {
            return false;
        }
        return !before.equals(now);
    }

    private void showPreviousHtml(ThreadPostInfo row) {
        if (mContext == null) {
            return;
        }
        CharSequence text;
        if (!TextUtils.isEmpty(row.previousHtml)) {
            text = Html.fromHtml(row.previousHtml, Html.FROM_HTML_MODE_LEGACY);
        } else if (!TextUtils.isEmpty(row.previousRawContent)) {
            // 只留了原文没留渲染结果的楼，直接按纯文本给，别让「看修改前内容」变成空弹窗
            text = row.previousRawContent
                    .replaceAll("(?i)<\\s*br\\s*/?\\s*>", "\n");
        } else {
            return;
        }
        new AlertDialog.Builder(mContext)
                .setTitle("原数据（云端修改前）")
                .setMessage(text)
                .setPositiveButton("关闭", null)
                .show();
    }

    private LocalWebView createLocalWebView() {
        LocalWebView localWebView = new LocalWebView(mContext);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMarginStart(mContext.getResources().getDimensionPixelSize(R.dimen.material_standard_half));
        lp.setMarginEnd(mContext.getResources().getDimensionPixelSize(R.dimen.material_standard_half));
        localWebView.setLayoutParams(lp);
        return localWebView;
    }

    private void onBindContentView(ArticleViewHolder holder, ThreadPostInfo row, int position) {
        String html = row.formatHtml;
        if (html != null) {
            if (mLocalWebViews != null) {
                LocalWebView localWebView = mLocalWebViews[position];
                if (localWebView == null) {
                    localWebView = createLocalWebView();
                    mLocalWebViews[position] = localWebView;
                }
                if (localWebView != holder.contentTV) {
                    holder.contentContainer.removeView(holder.contentTV);
                    if (localWebView.getParent() != null) {
                        ((ViewGroup) localWebView.getParent()).removeView(localWebView);
                    }
                    holder.contentTV = localWebView;
                    holder.contentContainer.addView(localWebView);
                }
            } else if (holder.contentTV == null) {
                holder.contentTV = createLocalWebView();
                holder.contentContainer.addView(holder.contentTV);
            }
            holder.contentTV.getWebViewClientEx().setImgUrls(row.imageUrlList);
            holder.contentTV.loadDataWithBaseURL(null, html, "text/html", "utf-8", null);
        } else {
            holder.contentTextView.setText(row.rawContent);
        }
    }

    private void onBindDeviceType(ImageView clientBtn, ThreadPostInfo row) {
        ClientModel clientModel = row.clientModel;
        if (clientModel == null) {
            clientBtn.setVisibility(View.GONE);
            clientBtn.setTag(null);
            return;
        } else if (clientModel == ClientModel.IOS) {
            clientBtn.setImageResource(R.drawable.ic_apple_12dp);
        } else if (clientModel == ClientModel.ANDROID) {
            clientBtn.setImageResource(R.drawable.ic_android_12dp);
        } else if (clientModel == ClientModel.WP) {
            clientBtn.setImageResource(R.drawable.ic_windows_12dp);
        } else {
            clientBtn.setImageResource(R.drawable.ic_smartphone_12dp);
        }
        clientBtn.setTag(row);
        clientBtn.setVisibility(View.VISIBLE);
    }

    @Override
    public long getItemId(int position) {
        return position;
    }

    @Override
    public int getItemCount() {
        return mData == null ? 0 : mData.postInfoList.size();
    }

    private void onBindAvatarView(ImageView avatarIv, ThreadPostInfo row) {
        final String avatarUrl = row.avatarUrl;
        final boolean downImg = PhoneConfiguration.getInstance().isAvatarLoadEnabled(mWifiConnected);

        ImageUtils.loadRoundCornerAvatar(avatarIv, avatarUrl, !downImg);
    }

}