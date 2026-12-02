package sp.phone.ui.adapter;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.Html;
import android.text.TextUtils;
import android.util.SparseArray;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.fragment.app.FragmentManager;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;

import com.justwen.androidnga.base.router.Router;

import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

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
import com.client.androidnga.core.data.html.AttachmentData;
import com.client.androidnga.core.data.model.ThreadInfo;
import com.client.androidnga.core.data.model.ThreadPostInfo;

import gov.anzong.androidnga.ui.ast.NgaAstPost;
import gov.anzong.androidnga.ui.ast.NgaAstPostView;
import gov.anzong.androidnga.ui.ast.NgaAstRenderPolicy;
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

    private static final int VIEW_TYPE_AST_VIEW = 2;

    /** 查看缓存帖子时不允许点赞、回复等写操作 */
    public static final String CACHE_MODE_TIP = "当前是查看缓存模式，不支持交互";

    private Context mContext;

    private boolean mReadOnly;

    private FragmentManager mFragmentManager;

    private ThreadInfo mData;

    private LayoutInflater mLayoutInflater;

    private ThemeManager mThemeManager = ThemeManager.getInstance();

    private LocalWebView[] mLocalWebViews = new LocalWebView[20];

    /** 已解析且确认可原生渲染的楼层；避免 getItemViewType 与 onBind 重复解析 */
    private final SparseArray<NgaAstPost> mAstCache = new SparseArray<>();

    /**
     * 每个 pid 最近一次解析对应的内容指纹。指纹一致说明这一楼内容没变，直接复用
     * [mAstCache]（或「已判定不支持」的结论），不再重新解析。
     * 网络刷新会重置整份数据，但绝大多数楼层内容是一致的，没必要整页重解析。
     */
    private final SparseArray<Integer> mAstFingerprint = new SparseArray<>();

    /** 后台预解析结果：pid → 可原生渲染的 AST。滚动到该楼时主线程直接取用 */
    private final ConcurrentHashMap<Integer, NgaAstPost> mPreParsed = new ConcurrentHashMap<>();

    /** 后台预解析对应的内容指纹，防止数据刷新后把旧内容的解析结果错配到新楼层 */
    private final ConcurrentHashMap<Integer, Integer> mPreParsedFingerprint = new ConcurrentHashMap<>();

    /**
     * 预解析线程。单线程即可：解析是纯 CPU、按楼层顺序排队，
     * 多线程只会跟主线程抢核，反而拖慢首屏。
     */
    private static final ExecutorService AST_EXECUTOR = Executors.newSingleThreadExecutor();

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

    /**
     * 差异刷新的比较规则。
     *
     * pid 用来认「是不是同一楼」——lou 会随删楼前后移动场景变化，不能当身份；
     * 内容则要逐项比：库里每次读出来的都是新对象，引用相等在这里没有意义。
     * 被云端删掉的楼不会从列表里消失（本地保留原内容 + 标注），所以「删除」体现为
     * 同一 pid 的 remoteDeleted 由 false 变 true，走 areContentsTheSame=false + payload 刷新。
     */
    private static class PostDiffCallback extends DiffUtil.Callback {

        private final List<ThreadPostInfo> mOldList;

        private final List<ThreadPostInfo> mNewList;

        PostDiffCallback(List<ThreadPostInfo> oldList, List<ThreadPostInfo> newList) {
            mOldList = oldList;
            mNewList = newList;
        }

        @Override
        public int getOldListSize() {
            return mOldList.size();
        }

        @Override
        public int getNewListSize() {
            return mNewList.size();
        }

        @Override
        public boolean areItemsTheSame(int oldPosition, int newPosition) {
            return mOldList.get(oldPosition).pid == mNewList.get(newPosition).pid;
        }

        @Override
        public boolean areContentsTheSame(int oldPosition, int newPosition) {
            return sameContent(mOldList.get(oldPosition), mNewList.get(newPosition), false, false);
        }

        @Override
        public Object getChangePayload(int oldPosition, int newPosition) {
            ThreadPostInfo oldRow = mOldList.get(oldPosition);
            ThreadPostInfo newRow = mNewList.get(newPosition);
            // 正文没动、只有「云端改过 / 云端删了」的标记变了：只重画底部标注，不动 WebView
            if (sameContent(oldRow, newRow, true, false)) {
                return PAYLOAD_CACHE_STATE;
            }
            if (sameContent(oldRow, newRow, false, true)) {
                return PAYLOAD_SCORE;
            }
            return null;
        }
    }

    /**
     * 两楼渲染结果是否等价（DiffUtil 与 payload 判定共用）。
     *
     * **热点回复必须参与比较**：热评是 0 楼的一部分，只在服务端更新、正文不变的场景里
     * 它照样会变。漏掉它 DiffUtil 会判「内容相同」直接不重绑，指纹再全也没机会被重新评估。
     *
     * **图片尺寸表不参与**：尺寸回写是布局数据的补全，不是内容变化；放进来会让每次
     * 回写都触发整楼重绑，等于把要修的抖动又引回来。
     */
    static boolean sameContent(ThreadPostInfo a, ThreadPostInfo b,
                               boolean ignoreCacheState, boolean ignoreScore) {
        if (a == b) {
            return true;
        }
        if (a == null || b == null) {
            return false;
        }
        if (a.pid != b.pid || a.lou != b.lou) {
            return false;
        }
        if (!ignoreScore && a.score != b.score) {
            return false;
        }
        if (!ignoreCacheState
                && (a.remoteDeleted != b.remoteDeleted
                || !Objects.equals(a.previousRawContent, b.previousRawContent)
                || !Objects.equals(a.previousHtml, b.previousHtml))) {
            return false;
        }
        return Objects.equals(a.rawContent, b.rawContent)
                && Objects.equals(a.formatHtml, b.formatHtml)
                && Objects.equals(a.author, b.author)
                && a.authorId == b.authorId
                && Objects.equals(a.subject, b.subject)
                && Objects.equals(a.vote, b.vote)
                && Objects.equals(a.postDate, b.postDate)
                && Objects.equals(a.signature, b.signature)
                && Objects.equals(a.alterInfo, b.alterInfo)
                && a.clientModel == b.clientModel
                && a.isBlocked == b.isBlocked
                && a.isAnonymous == b.isAnonymous
                && a.isMuted == b.isMuted
                && Objects.equals(a.muteTime, b.muteTime)
                && a.isNuked == b.isNuked
                && a.isThreadAuthor == b.isThreadAuthor
                && Objects.equals(a.postCount, b.postCount)
                && Objects.equals(a.reputation, b.reputation)
                && Objects.equals(a.memberGroup, b.memberGroup)
                && Objects.equals(a.avatarUrl, b.avatarUrl)
                && a.imageUrlList.equals(b.imageUrlList)
                && a.isComment == b.isComment
                && sameComments(a.comments, b.comments)
                // 热评是 0 楼内容的一部分，口径与 contentFingerprint 保持一致
                && sameHotReplies(a.hotReplies, b.hotReplies);
    }

    /**
     * 热点回复只比渲染真正读取的字段，与 [contentFingerprint] 里那段累加口径一致。
     *
     * 顺序也要比：服务端按热度重排时，即使集合没变，展示顺序变了也得重画。
     */
    private static boolean sameHotReplies(List<ThreadPostInfo> a, List<ThreadPostInfo> b) {
        if (a == b) {
            return true;
        }
        if (a == null || b == null || a.size() != b.size()) {
            return false;
        }
        for (int i = 0; i < a.size(); i++) {
            ThreadPostInfo left = a.get(i);
            ThreadPostInfo right = b.get(i);
            if (left == null || right == null) {
                if (left != right) {
                    return false;
                }
                continue;
            }
            if (left.pid != right.pid
                    || left.lou != right.lou
                    || !Objects.equals(left.rawContent, right.rawContent)
                    || !Objects.equals(left.author, right.author)
                    || !Objects.equals(left.avatarUrl, right.avatarUrl)
                    || !Objects.equals(left.postDate, right.postDate)
                    || !Objects.equals(left.alterInfo, right.alterInfo)) {
                return false;
            }
        }
        return true;
    }

    /** 楼中楼只比一层：外层的这些字段已经保证没变，这里只看渲染出来的评论内容 */
    private static boolean sameComments(List<ThreadPostInfo> a, List<ThreadPostInfo> b) {
        if (a == b) {
            return true;
        }
        if (a == null || b == null || a.size() != b.size()) {
            return false;
        }
        for (int i = 0; i < a.size(); i++) {
            ThreadPostInfo left = a.get(i);
            ThreadPostInfo right = b.get(i);
            if (left == null || right == null) {
                if (left != right) {
                    return false;
                }
                continue;
            }
            if (left.pid != right.pid
                    || !Objects.equals(left.rawContent, right.rawContent)
                    || !Objects.equals(left.formatHtml, right.formatHtml)
                    || !Objects.equals(left.author, right.author)) {
                return false;
            }
        }
        return true;
    }

    public class ArticleViewHolder extends RecyclerView.ViewHolder {

        TextView nickNameTV;

        LocalWebView contentTV;

        NgaAstPostView astView;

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
        List<ThreadPostInfo> oldList = mData == null ? null : mData.postInfoList;
        mData = data;
        List<ThreadPostInfo> newList = data == null ? java.util.Collections.emptyList() : data.postInfoList;
        // 不再 clear mAstCache：按 pid + 内容指纹复用。
        // 网络刷新会把整页数据换掉，但绝大多数楼层内容是一致的，
        // 清空等于让首屏布局阶段把 20 楼全部重新做一遍 AST 解析。
        preParseInBackground(newList);
        if (oldList == null || oldList.isEmpty() || newList.isEmpty()) {
            notifyDataSetChanged();
            return;
        }
        // 先展示本地缓存、网络回来后再更新时，用差异刷新而不是整体重建：
        // RecyclerView 会自己处理插入位置、只重绘真正变了的楼层，滚动位置和图片都不丢。
        DiffUtil.DiffResult result = DiffUtil.calculateDiff(new PostDiffCallback(oldList, newList));
        result.dispatchUpdatesTo(this);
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
        if (getAstPost(row) != null) {
            return VIEW_TYPE_AST_VIEW;
        }
        return TextUtils.isEmpty(row.formatHtml) ? VIEW_TYPE_NATIVE_VIEW : VIEW_TYPE_WEB_VIEW;
    }

    /**
     * 缓存“可原生渲染”的判断结果。是否可原生渲染统一由 NgaAstRenderPolicy 判定：
     * 正文、标题、签名、楼中楼、附件、投票都已纳入原生渲染范围；
     * 只有楼层本身是楼中楼展开项、缺少原始 HTML，或正文/签名/楼中楼里出现
     * 不支持的标签、跨行单元格、表格套表格时，才回退 WebView。
     */
    private NgaAstPost getAstPost(ThreadPostInfo row) {
        if (row == null) {
            return null;
        }
        int fingerprint = contentFingerprint(row);
        Integer known = mAstFingerprint.get(row.pid);
        if (known != null && known == fingerprint) {
            // 这一楼同样的内容已经解析过（且结论已记住），直接返回缓存
            return mAstCache.get(row.pid);
        }
        Integer preParsedFp = mPreParsedFingerprint.get(row.pid);
        if (preParsedFp != null && preParsedFp == fingerprint) {
            // 后台线程已经解析过同一份内容，主线程只需取结果
            NgaAstPost preParsed = mPreParsed.get(row.pid);
            rememberAst(row.pid, fingerprint, preParsed);
            return preParsed;
        }
        // 走到这里说明后台预解析还没轮到这一楼（或压根没排队），只能在主线程同步解析兜底
        NgaAstPost astPost = NgaAstRenderPolicy.parsePostIfSupported(row);
        rememberAst(row.pid, fingerprint, astPost);
        return astPost;
    }

    /** 记录某一楼的解析结论：astPost 为 null 表示「不支持原生渲染」，同样要记住，避免反复解析 */
    private void rememberAst(int pid, int fingerprint, NgaAstPost astPost) {
        mAstFingerprint.put(pid, fingerprint);
        if (astPost == null) {
            mAstCache.remove(pid);
        } else {
            mAstCache.put(pid, astPost);
        }
    }

    /**
     * 把还没解析过的楼层丢到后台线程预先解析，主线程布局到该楼时直接命中结果。
     * <p>
     * 单线程串行执行：解析是纯 CPU 工作，多开线程只会和主线程抢核，
     * 反而拖慢首屏那几个真正要画的楼层。
     */
    private void preParseInBackground(List<ThreadPostInfo> rows) {
        if (rows == null || rows.isEmpty()) {
            return;
        }
        ArrayList<ThreadPostInfo> pending = new ArrayList<>();
        for (ThreadPostInfo row : rows) {
            if (row == null) {
                continue;
            }
            int fingerprint = contentFingerprint(row);
            Integer known = mAstFingerprint.get(row.pid);
            if (known != null && known == fingerprint) {
                continue;
            }
            Integer preParsedFp = mPreParsedFingerprint.get(row.pid);
            if (preParsedFp != null && preParsedFp == fingerprint) {
                continue;
            }
            pending.add(row);
        }
        if (pending.isEmpty()) {
            return;
        }
        AST_EXECUTOR.execute(() -> {
            for (ThreadPostInfo row : pending) {
                int fingerprint = contentFingerprint(row);
                try {
                    NgaAstPost astPost = NgaAstRenderPolicy.parsePostIfSupported(row);
                    mPreParsedFingerprint.put(row.pid, fingerprint);
                    if (astPost == null) {
                        // 判定为「不支持原生渲染」也是结论，记下指纹让主线程不用再解析一遍
                        mPreParsed.remove(row.pid);
                    } else {
                        mPreParsed.put(row.pid, astPost);
                    }
                } catch (Throwable t) {
                    // 解析异常不影响主线程：清掉预解析记录，让主线程按原路径重新解析一次
                    mPreParsedFingerprint.remove(row.pid);
                    mPreParsed.remove(row.pid);
                }
            }
        });
    }

    /**
     * 一楼的「内容指纹」：只覆盖原生渲染真正会读取的字段。
     * 指纹一致就说明这一楼的渲染结果不会变，可以复用上一次的解析结果。
     *
     * 热点回复必须算进来：它是 0 楼的一部分，服务端改了热评而正文没动时，
     * 指纹不变就会一直复用旧的 AST。图片尺寸表反过来不能算：它是布局补全，
     * 一写就变指纹会让整楼反复重解析。
     */
    static int contentFingerprint(ThreadPostInfo row) {
        int h = 17;
        h = 31 * h + hashOf(row.rawContent);
        h = 31 * h + hashOf(row.formatHtml);
        h = 31 * h + hashOf(row.signature);
        h = 31 * h + hashOf(row.subject);
        h = 31 * h + hashOf(row.vote);
        h = 31 * h + (row.isComment ? 1 : 0);
        if (row.hotReplies != null) {
            h = 31 * h + row.hotReplies.size();
            for (ThreadPostInfo hot : row.hotReplies) {
                if (hot == null) {
                    continue;
                }
                h = 31 * h + hot.pid;
                h = 31 * h + hot.lou;
                h = 31 * h + hashOf(hot.rawContent);
                h = 31 * h + hashOf(hot.author);
                h = 31 * h + hashOf(hot.avatarUrl);
                h = 31 * h + hashOf(hot.postDate);
                h = 31 * h + hashOf(hot.alterInfo);
            }
        }
        if (row.attachInfo != null) {
            for (AttachmentData attachment : row.attachInfo) {
                h = 31 * h + hashOf(attachment == null ? null : attachment.getAttachUrl());
                h = 31 * h + hashOf(attachment == null ? null : attachment.getThumb());
            }
        }
        if (row.comments != null) {
            h = 31 * h + row.comments.size();
            for (ThreadPostInfo comment : row.comments) {
                if (comment == null) {
                    continue;
                }
                h = 31 * h + hashOf(comment.author);
                h = 31 * h + hashOf(comment.avatarUrl);
                h = 31 * h + hashOf(comment.postDate);
                h = 31 * h + hashOf(comment.rawContent);
            }
        }
        return h;
    }

    private static int hashOf(String value) {
        return value == null ? 0 : value.hashCode();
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
        } else if (viewType == VIEW_TYPE_AST_VIEW) {
            viewHolder.contentTextView.setVisibility(View.GONE);
            viewHolder.astView = new NgaAstPostView(parent.getContext());
            FrameLayout.LayoutParams astParams = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            // 与 WebView 楼层保持同一套左右边距，否则原生楼和回退楼混排时会左右错开
            int halfMargin = parent.getContext().getResources().getDimensionPixelSize(R.dimen.material_standard_half);
            astParams.setMarginStart(halfMargin);
            astParams.setMarginEnd(halfMargin);
            viewHolder.astView.setLayoutParams(astParams);
            viewHolder.contentContainer.addView(viewHolder.astView);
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

    /** 差异刷新时只更新底部标注（正文没变，重载 WebView 会闪一下） */
    private static final Object PAYLOAD_CACHE_STATE = new Object();

    /** 差异刷新时只更新点赞数 */
    private static final Object PAYLOAD_SCORE = new Object();

    /**
     * 带 payload 的局部刷新：正文没变时别整个重绑，
     * 只把「云端已修改 / 云端已删除」那行标注重画一遍。
     */
    @Override
    public void onBindViewHolder(@NonNull ArticleViewHolder holder, int position, @NonNull List<Object> payloads) {
        if (payloads.isEmpty() || mData == null || position < 0 || position >= mData.postInfoList.size()) {
            onBindViewHolder(holder, position);
            return;
        }
        ThreadPostInfo row = mData.postInfoList.get(position);
        boolean bodyChanged = false;
        boolean needCacheState = false;
        for (Object payload : payloads) {
            if (payload == PAYLOAD_CACHE_STATE) {
                needCacheState = true;
            } else if (payload == PAYLOAD_SCORE) {
                holder.scoreTv.setText(MessageFormat.format("{0}", row.score));
            } else {
                bodyChanged = true;
            }
        }
        if (bodyChanged) {
            onBindViewHolder(holder, position);
        } else if (needCacheState) {
            bindCacheState(holder, row);
        }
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

        holder.detailTv.setText(String.format("级别：%s   威望：%s   发帖：%s",
                postInfo.memberGroup, formatReputation(postInfo.reputation),
                formatPostCount(postInfo.postCount)));
        bindCacheState(holder, row);

    }

    /**
     * 楼层资料里的威望。
     *
     * null 表示这一楼没拿到威望值（匿名楼、资料缺失的占位用户在 {@code __U} 里不带 rvrc），
     * 不是 0 威望，显示「未知」；有值时保持原来 {@code %s} 的输出形态（1.0、1.2）。
     */
    private static String formatReputation(Float reputation) {
        return reputation == null ? "未知" : String.valueOf(reputation);
    }

    /**
     * 楼层资料里的发帖数。
     *
     * 匿名楼在 {@code __U} 里只带 username / memberid，服务端不给 postnum，解析结果就是 null，
     * 直接交给 {@code %s} 会在界面上打出字面量 "null"。这里统一兜底成「未知」。
     *
     * 同时挡住字符串形态的 "null"：App 通道的 {@code it.postnum.toString()} 是对可空值调用，
     * 字段一旦缺失就会得到这个字面量，缓存里也可能已经存过。
     */
    private static String formatPostCount(String postCount) {
        if (postCount == null) {
            return "未知";
        }
        String trimmed = postCount.trim();
        if (trimmed.isEmpty() || "null".equalsIgnoreCase(trimmed)) {
            return "未知";
        }
        return trimmed;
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

    /** 正文第一次画出内容时的回调，供 Fragment 决定什么时候撤 loading */
    private Runnable mOnFirstContentReady;

    public void setOnFirstContentReady(Runnable callback) {
        mOnFirstContentReady = callback;
    }

    /**
     * 把「原生楼层第一次画出来」接到 Fragment 的撤 loading 回调上。
     *
     * WebView 楼层靠 onPageCommitVisible 通知，原生楼层没有这个事件；不接这一路的话，
     * 整页都是原生楼层时首帧信号永远不来，只能等 Fragment 的兜底超时，缓存命中也要空等。
     */
    private void bindFirstContentReady(NgaAstPostView astView) {
        if (mOnFirstContentReady == null) {
            astView.setOnFirstDrawListener(null);
            return;
        }
        astView.setOnFirstDrawListener(() -> {
            Runnable callback = mOnFirstContentReady;
            if (callback != null) {
                callback.run();
            }
        });
    }

    private LocalWebView createLocalWebView() {
        LocalWebView localWebView = new LocalWebView(mContext);
        localWebView.setOnFirstFrameListener(() -> {
            Runnable callback = mOnFirstContentReady;
            if (callback != null) {
                callback.run();
            }
        });
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMarginStart(mContext.getResources().getDimensionPixelSize(R.dimen.material_standard_half));
        lp.setMarginEnd(mContext.getResources().getDimensionPixelSize(R.dimen.material_standard_half));
        localWebView.setLayoutParams(lp);
        return localWebView;
    }

    private void onBindContentView(ArticleViewHolder holder, ThreadPostInfo row, int position) {
        NgaAstPost ast = getAstPost(row);
        if (ast != null && holder.astView != null) {
            holder.astView.setPost(ast);
            holder.astView.setVisibility(View.VISIBLE);
            holder.contentTextView.setVisibility(View.GONE);
            if (holder.contentTV != null) {
                holder.contentTV.setVisibility(View.GONE);
            }
            bindFirstContentReady(holder.astView);
            return;
        }
        if (holder.astView != null) {
            holder.astView.setVisibility(View.GONE);
        }

        String html = row.formatHtml;
        if (html != null) {
            holder.contentTextView.setVisibility(View.GONE);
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