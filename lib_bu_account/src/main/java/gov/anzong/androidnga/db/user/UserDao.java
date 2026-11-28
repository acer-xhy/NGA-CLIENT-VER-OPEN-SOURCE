package gov.anzong.androidnga.db.user;

import androidx.room.Dao;
import androidx.room.Delete;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;

import java.util.List;

import sp.phone.common.User;

/**
 * @author yangyihang
 */
@Dao
public interface UserDao {

    /**
     * sort_order 是显式顺序；同一 sort_order 的旧数据再按 rowid 稳定排序。
     * 活动账号用 is_active / uid 定位，不依赖列表下标。
     */
    @Query("SELECT * from users ORDER BY sort_order ASC, rowid ASC")
    List<User> loadUser();

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void updateUsers(User... users);

    @Delete
    void removeUsers(User... users);

}
