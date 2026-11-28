package sp.phone.common;

import androidx.annotation.NonNull;
import androidx.room.ColumnInfo;
import androidx.room.Entity;
import androidx.room.Ignore;
import androidx.room.PrimaryKey;

import gov.anzong.androidnga.common.base.JavaBean;

/**
 * @author Justwen
 * @date 2017/12/26
 */
@Entity(tableName = "users")
public class User implements JavaBean {

    @ColumnInfo(name = "cid")
    public String mCid;

    @NonNull
    @PrimaryKey
    @ColumnInfo(name = "uid")
    public String mUserId;

    @ColumnInfo(name = "nick_name")
    public String mNickName;

    @ColumnInfo(name = "avatar_url")
    public String mAvatarUrl;

    /**
     * 账号在列表中的位置。以前顺序只存在于内存列表（DB 读回来是 rowid 顺序，未定义），
     * 现在显式落库，让「哪个账号排第几」成为可信约定。
     */
    @ColumnInfo(name = "sort_order", defaultValue = "0")
    public int mSortOrder;

    /**
     * 当前活动账号标记。活动账号以 uid 为准，索引只是列表位置；
     * 落库是为了脱离 SharedPreferences 也能恢复“当前是谁”。
     */
    @ColumnInfo(name = "is_active", defaultValue = "0")
    public boolean mIsActive;

    public User() {
    }

    @Ignore
    public User(@NonNull String userId, String nickName, String cid) {
        mUserId = userId;
        mNickName = nickName;
        mCid = cid;
    }

    @Ignore
    public User(@NonNull String userId, String nickName) {
        mUserId = userId;
        mNickName = nickName;
    }

    public String getAvatarUrl() {
        return mAvatarUrl;
    }

    public void setAvatarUrl(String avatarUrl) {
        mAvatarUrl = avatarUrl;
    }

    public String getUserId() {
        return mUserId;
    }

    public void setUserId(String userId) {
        mUserId = userId;
    }

    public String getCid() {
        return mCid;
    }

    public void setCid(String cid) {
        mCid = cid;
    }

    public String getNickName() {
        return mNickName;
    }

    public void setNickName(String nickName) {
        mNickName = nickName;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof User && mUserId.equals(((User) obj).getUserId());
    }

    @NonNull
    @Override
    public String toString() {
        return "User{" +
                "mCid='" + mCid + '\'' +
                ", mUserId='" + mUserId + '\'' +
                ", mNickName='" + mNickName + '\'' +
                ", mAvatarUrl='" + mAvatarUrl + '\'' +
                '}';
    }

    public String toShortString() {
        return mUserId + '/' + mNickName;
    }
}
