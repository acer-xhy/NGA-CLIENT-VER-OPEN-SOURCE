package gov.anzong.androidnga.db;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.room.Database;
import androidx.room.Room;
import androidx.room.RoomDatabase;
import androidx.room.migration.Migration;
import androidx.sqlite.db.SupportSQLiteDatabase;

import gov.anzong.androidnga.db.user.UserDao;
import sp.phone.common.User;

/**
 * @author yangyihang
 */
@Database(entities = {User.class}, version = 2, exportSchema = true)
public abstract class AppDatabase extends RoomDatabase {

    private static final String MAIN_DB_NAME = "app_database.db";

    private static volatile AppDatabase sInstance;

    /**
     * 1 → 2：users 增加 sort_order，把「账号排第几」从内存约定变成可信的库内数据。
     * 旧库没有该列，统一置 0；迁移前的顺序本来就是 rowid 顺序，行为不变。
     */
    static final Migration MIGRATION_1_2 = new Migration(1, 2) {
        @Override
        public void migrate(@NonNull SupportSQLiteDatabase database) {
            database.execSQL("ALTER TABLE users ADD COLUMN sort_order INTEGER NOT NULL DEFAULT 0");
        }
    };

    public static void init(Context context) {
        if (sInstance == null) {
            synchronized (AppDatabase.class) {
                if (sInstance == null) {
                    // 不再开 allowMainThreadQueries：查询必须显式切到后台线程，
                    // 避免以后表变大时，一条 SQL 直接卡住 UI。
                    sInstance = Room.databaseBuilder(context.getApplicationContext(),
                                    AppDatabase.class, MAIN_DB_NAME)
                            .addMigrations(MIGRATION_1_2)
                            .build();
                }
            }
        }
    }

    public static AppDatabase getInstance() {
        if (sInstance == null) {
            throw new IllegalStateException("AppDatabase 尚未初始化，请先在 Application 中调用 init()");
        }
        return sInstance;
    }

    public abstract UserDao userDao();

}
