package sp.phone.ui.adapter;

import android.content.Context;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import gov.anzong.androidnga.R;
import gov.anzong.androidnga.account.AccountDataScope;
import gov.anzong.androidnga.base.util.ThreadUtils;
import gov.anzong.androidnga.db.cache.CacheDatabase;
import gov.anzong.androidnga.db.cache.CacheTopicEntity;
import sp.phone.common.PhoneConfiguration;
import com.client.androidnga.core.data.model.ThreadPageInfo;
import sp.phone.param.TopicTitleHelper;
import sp.phone.rxjava.RxUtils;
import sp.phone.theme.ThemeManager;

public class TopicListAdapter extends BaseAppendableAdapter<ThreadPageInfo, TopicListAdapter.TopicViewHolder> {

    /** 阅读进度：tid → 上次读到的楼层/总楼数，用来在列表里标新增回复 */
    private Map<Integer, CacheTopicEntity> mProgressMap;

    public TopicListAdapter(Context context) {
        super(context);
    }

    @Override
    public TopicViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        TopicViewHolder viewHolder = new TopicViewHolder(LayoutInflater.from(mContext).inflate(R.layout.list_topic, parent, false));
        viewHolder.title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, PhoneConfiguration.getInstance().getTopicTitleSize());
        RxUtils.clicks(viewHolder.itemView, mOnClickListener);
        viewHolder.itemView.setOnLongClickListener(mOnLongClickListener);
        return viewHolder;
    }

    @Override
    public void setData(List<ThreadPageInfo> dataList) {
        if (dataList == null) {
            super.setData(null);
        } else {
            super.appendData(dataList);
        }
        loadProgressAsync();
    }

    /** 批量读阅读进度（后台线程），回来后在列表里显示「31 (+6)」 */
    private void loadProgressAsync() {
        final int count = getItemCount();
        if (count == 0) {
            mProgressMap = null;
            return;
        }
        final List<Integer> tids = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            ThreadPageInfo info = getItem(i);
            if (info != null && info.getTid() != 0) {
                tids.add(info.getTid());
            }
        }
        if (tids.isEmpty()) {
            return;
        }
        ThreadUtils.postOnSubThread(() -> {
            List<CacheTopicEntity> topics = CacheDatabase.getInstance().cacheDao()
                    .loadTopicsByTids(AccountDataScope.INSTANCE.currentUid(), tids);
            Map<Integer, CacheTopicEntity> map = new HashMap<>();
            for (CacheTopicEntity topic : topics) {
                map.put(topic.getTid(), topic);
            }
            ThreadUtils.postOnMainThread(() -> {
                mProgressMap = map;
                notifyDataSetChanged();
            });
        });
    }

    @Override
    public void onBindViewHolder(@NonNull TopicViewHolder holder, int position) {

        ThreadPageInfo info = getItem(position);
        info.setPosition(position);
        holder.itemView.setTag(info);

        handleJsonList(holder, info);
        if (!PhoneConfiguration.getInstance().useSolidColorBackground()) {
            holder.itemView.setBackgroundResource(ThemeManager.getInstance().getBackgroundColor(position));
        }
    }

    private void handleJsonList(TopicViewHolder holder, ThreadPageInfo entry) {

        if (entry == null) {
            return;
        }
        holder.author.setText(entry.getAuthor());
        holder.lastReply.setText(entry.getLastPoster());
        holder.num.setText(buildReplyText(entry));
        holder.title.setText(TopicTitleHelper.handleTitleFormat(entry));
    }

    /** 有阅读进度时显示「回复数 (+新增)」，没读过就只显示回复数 */
    private String buildReplyText(ThreadPageInfo entry) {
        int replies = entry.getReplies();
        CacheTopicEntity progress = mProgressMap == null ? null : mProgressMap.get(entry.getTid());
        if (progress == null || progress.getReadRows() <= 0) {
            return String.valueOf(replies);
        }
        // 中间删过楼时最后一楼的楼层号可能大于 rows - 1，封顶到 rows - 1
        int read = Math.min(progress.getReadFloor(), progress.getReadRows() - 1);
        int unread = Math.max(0, replies - read);
        return unread > 0 ? replies + " (+" + unread + ")" : String.valueOf(replies);
    }

    public class TopicViewHolder extends RecyclerView.ViewHolder {

        public TextView num;

        public TextView title;

        public TextView author;

        public TextView lastReply;

        public TopicViewHolder(View itemView) {
            super(itemView);
            num = itemView.findViewById(R.id.num);
            title = itemView.findViewById(R.id.title);
            author = itemView.findViewById(R.id.author);
            lastReply = itemView.findViewById(R.id.last_reply);
        }
    }
}
