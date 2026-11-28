package gov.anzong.androidnga.db.cache

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * 本地帖子库。和账号库（lib_bu_account 的 AppDatabase）分开：
 * 帖子数据与阅读进度只服务 app 模块，独立库可以单独清理、单独迁移，不牵连登录态。
 *
 * 这张库同时承担三件事，都是一份 tid 主键的表：
 * 1. 浏览留存：帖子详情每翻一页就写一页，下次网络失败时直接从库渲染
 * 2. 主动缓存：「我的缓存」里 [CacheTopicEntity.isCached] 为 true 的帖子
 * 3. 阅读进度：页码/页内位置/最远楼层/总楼数直接写在 [CacheTopicEntity] 上，不再单开 progress 库
 */
@Database(
    entities = [CacheTopicEntity::class, CachePageEntity::class, CachePostEntity::class],
    version = 4,
    exportSchema = true
)
abstract class CacheDatabase : RoomDatabase() {

    abstract fun cacheDao(): CacheDao

    companion object {

        private const val DB_NAME = "cache_database.db"

        /**
         * 1→2：帖子表增加「是否主动缓存」与阅读进度四列。
         * 旧库里已有的记录都是用户手动缓存下来的，迁移后统一置 isCached = 1；
         * 阅读进度列留 0，表示还没读过。
         */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE cache_topic ADD COLUMN isCached INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE cache_topic ADD COLUMN readPage INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE cache_topic ADD COLUMN readIndex INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE cache_topic ADD COLUMN readFloor INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE cache_topic ADD COLUMN readRows INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE cache_topic ADD COLUMN readAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE cache_topic SET isCached = 1")
            }
        }

        @Volatile
        private var sInstance: CacheDatabase? = null
        /**
         * 2→3：楼层表增加「原数据」与「云端已删除」标记。
         * 只加列不动数据，旧楼层默认没有改动快照、也没有被标记删除。
         */
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE cache_post ADD COLUMN previousHtml TEXT")
                db.execSQL("ALTER TABLE cache_post ADD COLUMN previousRawContent TEXT")
                db.execSQL("ALTER TABLE cache_post ADD COLUMN remoteDeleted INTEGER NOT NULL DEFAULT 0")
            }
        }

        /**
         * 3→4：清掉早期试验建的作者页表。
         * 作者视图后来改成独立页面、完全走网络，不再需要单独的作者页表；表不存在时 DROP 是空操作。
         */
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP TABLE IF EXISTS cache_author_page")
            }
        }

        /**
         * 只看某人已经改成独立页面、完全走网络，不再往这个库写作者发言。
         * 旧版本可能留下 page = 0 的作者缓存槽（正常整帖页从 1 开始），
         * 每次打开库时顺手清掉，避免这些死数据继续占体积。
         */
        private val CLEANUP_CALLBACK = object : RoomDatabase.Callback() {
            override fun onOpen(db: SupportSQLiteDatabase) {
                super.onOpen(db)
                db.execSQL("DELETE FROM cache_post WHERE page = 0")
                db.execSQL("DELETE FROM cache_page WHERE page = 0")
            }
        }

        @JvmStatic
        fun init(context: Context) {
            if (sInstance == null) {
                synchronized(CacheDatabase::class.java) {
                    if (sInstance == null) {
                        sInstance = Room.databaseBuilder(
                            context.applicationContext,
                            CacheDatabase::class.java,
                            DB_NAME
                        ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                            .addCallback(CLEANUP_CALLBACK)
                            .build()
                    }
                }
            }
        }

        @JvmStatic
        fun getInstance(): CacheDatabase {
            return sInstance ?: throw IllegalStateException("CacheDatabase 尚未初始化，请先在 Application 中调用 init()")
        }
    }
}
