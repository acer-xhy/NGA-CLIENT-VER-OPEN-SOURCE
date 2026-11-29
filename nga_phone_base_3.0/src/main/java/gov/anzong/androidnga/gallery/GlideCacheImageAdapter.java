package gov.anzong.androidnga.gallery;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import gov.anzong.androidnga.R;

/**
 * Glide 磁盘缓存的图片网格：浏览态点击看大图，长按进入多选。
 *
 * <p>缩略图直接解码缓存文件本身，所以显式关掉磁盘缓存策略——否则 Glide 会把同一张图
 * 再往缓存目录里写一份，越看越多。
 */
public class GlideCacheImageAdapter extends RecyclerView.Adapter<GlideCacheImageAdapter.ViewHolder> {

    public interface Listener {

        void onItemClick(int position);

        void onItemLongClick(int position);

        /** 选中数量或选择模式变化，界面据此更新底部操作栏。 */
        void onSelectionChanged();
    }

    private static final Object PAYLOAD_SELECTION = new Object();

    private final List<File> mFiles = new ArrayList<>();

    private final Set<Integer> mSelected = new LinkedHashSet<>();

    private final Listener mListener;

    private int mItemSize;

    private boolean mSelectionMode;

    public GlideCacheImageAdapter(Listener listener) {
        mListener = listener;
    }

    public void submit(List<File> files) {
        mFiles.clear();
        if (files != null) {
            mFiles.addAll(files);
        }
        mSelected.clear();
        mSelectionMode = false;
        notifyDataSetChanged();
    }

    /** 格子边长，取网格列宽，保证每行四列等宽。 */
    public void setItemSize(int itemSize) {
        if (itemSize <= 0 || itemSize == mItemSize) {
            return;
        }
        mItemSize = itemSize;
        notifyDataSetChanged();
    }

    public boolean isSelectionMode() {
        return mSelectionMode;
    }

    public void enterSelectionMode(int position) {
        mSelectionMode = true;
        mSelected.clear();
        mSelected.add(position);
        notifyDataSetChanged();
        mListener.onSelectionChanged();
    }

    public void exitSelectionMode() {
        mSelectionMode = false;
        mSelected.clear();
        notifyDataSetChanged();
        mListener.onSelectionChanged();
    }

    public boolean isAllSelected() {
        return !mFiles.isEmpty() && mSelected.size() == mFiles.size();
    }

    public void selectAll(boolean select) {
        mSelected.clear();
        if (select) {
            for (int i = 0; i < mFiles.size(); i++) {
                mSelected.add(i);
            }
        }
        notifyDataSetChanged();
        mListener.onSelectionChanged();
    }

    public int getSelectedCount() {
        return mSelected.size();
    }

    @Override
    public int getItemCount() {
        return mFiles.size();
    }

    public File getItem(int position) {
        return mFiles.get(position);
    }

    public List<File> getSelectedFiles() {
        List<File> files = new ArrayList<>(mSelected.size());
        for (Integer index : mSelected) {
            if (index != null && index >= 0 && index < mFiles.size()) {
                files.add(mFiles.get(index));
            }
        }
        return files;
    }

    public List<File> getAllFiles() {
        return new ArrayList<>(mFiles);
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View itemView = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_glide_cache_image, parent, false);
        return new ViewHolder(itemView);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        bindItem(holder, position);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position, @NonNull List<Object> payloads) {
        if (!payloads.isEmpty()) {
            // 只是勾选状态变了，别重跑图片加载，否则网格会闪一下
            bindSelection(holder, position);
            return;
        }
        bindItem(holder, position);
    }

    private void bindItem(ViewHolder holder, int position) {
        if (mItemSize > 0) {
            ViewGroup.LayoutParams params = holder.itemView.getLayoutParams();
            if (params.height != mItemSize) {
                params.height = mItemSize;
                holder.itemView.setLayoutParams(params);
            }
        }
        bindSelection(holder, position);

        holder.itemView.setOnClickListener(v -> {
            int adapterPosition = holder.getAdapterPosition();
            if (adapterPosition == RecyclerView.NO_POSITION) {
                return;
            }
            if (mSelectionMode) {
                toggleSelection(adapterPosition);
            } else {
                mListener.onItemClick(adapterPosition);
            }
        });
        holder.itemView.setOnLongClickListener(v -> {
            int adapterPosition = holder.getAdapterPosition();
            if (adapterPosition == RecyclerView.NO_POSITION) {
                return false;
            }
            if (!mSelectionMode) {
                mListener.onItemLongClick(adapterPosition);
            }
            return true;
        });

        File file = mFiles.get(position);
        int size = mItemSize > 0 ? mItemSize : 256;
        Glide.with(holder.image)
                .load(file)
                // 这里的 file 本身就是 Glide 的磁盘缓存条目。以本地文件为源、再做 centerCrop 缩放时，
                // 默认的 AUTOMATIC 会按「本地源 + TRANSFORMED」为变换结果再写一份资源缓存，
                // 等于在同一个缓存目录里给每张图复制一个缩略图；网格列的又是目录里的全部文件，
                // 下次打开又多出新条目，条目数会成倍上涨（实测连续进三次：2 → 6 → 15 → 31）。
                // 因此这里关闭磁盘缓存，只吃内存缓存，避免自我复制。
                .diskCacheStrategy(DiskCacheStrategy.NONE)
                .override(size, size)
                .centerCrop()
                .into(holder.image);
    }

    private void bindSelection(ViewHolder holder, int position) {
        boolean selected = mSelectionMode && mSelected.contains(position);
        holder.overlay.setVisibility(selected ? View.VISIBLE : View.GONE);
        holder.mark.setVisibility(selected ? View.VISIBLE : View.GONE);
    }

    private void toggleSelection(int position) {
        if (!mSelected.remove(position)) {
            mSelected.add(position);
        }
        notifyItemChanged(position, PAYLOAD_SELECTION);
        mListener.onSelectionChanged();
    }

    static class ViewHolder extends RecyclerView.ViewHolder {

        final ImageView image;

        final View overlay;

        final TextView mark;

        ViewHolder(@NonNull View itemView) {
            super(itemView);
            image = itemView.findViewById(R.id.image);
            overlay = itemView.findViewById(R.id.check_overlay);
            mark = itemView.findViewById(R.id.check_mark);
        }
    }
}
