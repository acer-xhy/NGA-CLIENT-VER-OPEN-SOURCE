package gov.anzong.androidnga.db.cache

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import gov.anzong.androidnga.account.AccountDataScope

/**
 * 本地帖子库。和账号库（lib_bu_account 的 AppDatabase）分开：
 * 帖子数据与阅读进度只服务 app 模块，独立库可以单独清理、单独迁移，不牵连登录态。
 *
 * 这张库同时承担三件事，都是一份 tid 主键的表：
 * 1. 浏览留存：帖子详情每翻一页就写一页，下次网络失败时直接从库渲染
 * 2. 「我的缓存」列表：浏览写过的页和主动缓存的页按同一套逻辑入库（都标 isCached），按最近写入排序
 * 3. 阅读进度：页码/页内位置/最远楼层/总楼数直接写在 [CacheTopicEntity] 上，不再单开 progress 库
 */
@Database(
    entities = [CacheTopicEntity::class, CachePageEntity::class, CachePostEntity::class, TopicHistoryEntity::class],
    version = 11,
    exportSchema = true
)
abstract class CacheDatabase : RoomDatabase() {

    abstract fun cacheDao(): CacheDao

    abstract fun topicHistoryDao(): TopicHistoryDao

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
         * 4→5：缓存库按账号隔离。
         *
         * 三张表都要改主键，SQLite 不支持 ALTER 主键，只能重建表再搬数据。
         * 老数据没有 uid，统一归到「升级那一刻的活动账号」；之后新账号从空库开始。
         * 这一步只跑一次，之后各账号的读写都靠 DAO 里的 uid 条件隔离。
         */
        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                val legacyUid = AccountDataScope.legacyUid().replace("'", "''")

                // cache_topic
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `cache_topic_new` (" +
                            "`uid` TEXT NOT NULL, `tid` INTEGER NOT NULL, `subject` TEXT, `author` TEXT, " +
                            "`authorId` INTEGER NOT NULL, `fid` INTEGER NOT NULL, `replies` INTEGER NOT NULL, " +
                            "`lastPoster` TEXT, `postDate` INTEGER NOT NULL, `board` TEXT, `titleFont` TEXT, " +
                            "`type` INTEGER NOT NULL, `topicMisc` TEXT, `position` INTEGER NOT NULL, " +
                            "`pageCount` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, " +
                            "`isCached` INTEGER NOT NULL DEFAULT 0, `readPage` INTEGER NOT NULL DEFAULT 0, " +
                            "`readIndex` INTEGER NOT NULL DEFAULT 0, `readFloor` INTEGER NOT NULL DEFAULT 0, " +
                            "`readRows` INTEGER NOT NULL DEFAULT 0, `readAt` INTEGER NOT NULL DEFAULT 0, " +
                            "PRIMARY KEY(`uid`, `tid`))"
                )
                db.execSQL(
                    "INSERT INTO `cache_topic_new` (" +
                            "`uid`, `tid`, `subject`, `author`, `authorId`, `fid`, `replies`, `lastPoster`, " +
                            "`postDate`, `board`, `titleFont`, `type`, `topicMisc`, `position`, `pageCount`, " +
                            "`updatedAt`, `isCached`, `readPage`, `readIndex`, `readFloor`, `readRows`, `readAt`) " +
                            "SELECT '$legacyUid', `tid`, `subject`, `author`, `authorId`, `fid`, `replies`, " +
                            "`lastPoster`, `postDate`, `board`, `titleFont`, `type`, `topicMisc`, `position`, " +
                            "`pageCount`, `updatedAt`, `isCached`, `readPage`, `readIndex`, `readFloor`, " +
                            "`readRows`, `readAt` FROM `cache_topic`"
                )
                db.execSQL("DROP TABLE `cache_topic`")
                db.execSQL("ALTER TABLE `cache_topic_new` RENAME TO `cache_topic`")

                // cache_page
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `cache_page_new` (" +
                            "`uid` TEXT NOT NULL, `tid` INTEGER NOT NULL, `page` INTEGER NOT NULL, " +
                            "`totalRows` INTEGER NOT NULL, `attachHost` TEXT, `cachedAt` INTEGER NOT NULL, " +
                            "PRIMARY KEY(`uid`, `tid`, `page`))"
                )
                db.execSQL(
                    "INSERT INTO `cache_page_new` " +
                            "(`uid`, `tid`, `page`, `totalRows`, `attachHost`, `cachedAt`) " +
                            "SELECT '$legacyUid', `tid`, `page`, `totalRows`, `attachHost`, `cachedAt` " +
                            "FROM `cache_page`"
                )
                db.execSQL("DROP TABLE `cache_page`")
                db.execSQL("ALTER TABLE `cache_page_new` RENAME TO `cache_page`")

                // cache_post
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `cache_post_new` (" +
                            "`uid` TEXT NOT NULL, `pid` INTEGER NOT NULL, `tid` INTEGER NOT NULL, " +
                            "`page` INTEGER NOT NULL, `fid` INTEGER NOT NULL, `author` TEXT, " +
                            "`authorId` INTEGER NOT NULL, `lou` INTEGER NOT NULL, `subject` TEXT, `vote` TEXT, " +
                            "`score` INTEGER NOT NULL, `postDate` TEXT, `signature` TEXT, `alterInfo` TEXT, " +
                            "`formatHtml` TEXT, `rawContent` TEXT, `clientModel` TEXT, `isBlocked` INTEGER NOT NULL, " +
                            "`isAnonymous` INTEGER NOT NULL, `isMuted` INTEGER NOT NULL, `muteTime` TEXT, " +
                            "`isNuked` INTEGER NOT NULL, `isThreadAuthor` INTEGER NOT NULL, `postCount` TEXT, " +
                            "`reputation` REAL NOT NULL, `memberGroup` TEXT, `avatarUrl` TEXT, " +
                            "`imageUrlListJson` TEXT, `isComment` INTEGER NOT NULL, `commentsJson` TEXT, " +
                            "`attachInfoJson` TEXT, `previousHtml` TEXT, `previousRawContent` TEXT, " +
                            "`remoteDeleted` INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(`uid`, `pid`))"
                )
                db.execSQL(
                    "INSERT INTO `cache_post_new` (" +
                            "`uid`, `pid`, `tid`, `page`, `fid`, `author`, `authorId`, `lou`, `subject`, `vote`, " +
                            "`score`, `postDate`, `signature`, `alterInfo`, `formatHtml`, `rawContent`, " +
                            "`clientModel`, `isBlocked`, `isAnonymous`, `isMuted`, `muteTime`, `isNuked`, " +
                            "`isThreadAuthor`, `postCount`, `reputation`, `memberGroup`, `avatarUrl`, " +
                            "`imageUrlListJson`, `isComment`, `commentsJson`, `attachInfoJson`, `previousHtml`, " +
                            "`previousRawContent`, `remoteDeleted`) " +
                            "SELECT '$legacyUid', `pid`, `tid`, `page`, `fid`, `author`, `authorId`, `lou`, " +
                            "`subject`, `vote`, `score`, `postDate`, `signature`, `alterInfo`, `formatHtml`, " +
                            "`rawContent`, `clientModel`, `isBlocked`, `isAnonymous`, `isMuted`, `muteTime`, " +
                            "`isNuked`, `isThreadAuthor`, `postCount`, `reputation`, `memberGroup`, `avatarUrl`, " +
                            "`imageUrlListJson`, `isComment`, `commentsJson`, `attachInfoJson`, `previousHtml`, " +
                            "`previousRawContent`, `remoteDeleted` FROM `cache_post`"
                )
                db.execSQL("DROP TABLE `cache_post`")
                db.execSQL("ALTER TABLE `cache_post_new` RENAME TO `cache_post`")
            }
        }

        /**
         * 5→6：楼层表主键加上 tid。
         *
         * 服务端给主楼的 pid 恒为 0，原来按 uid + pid 做主键时全站主楼共用一行：
         * 后浏览的帖子直接把上一帖的主楼整行覆盖（tid/page/lou/正文一起被改），
         * 上一帖第 1 页的主楼就凭空消失，合并规则还会把被覆盖的正文写进 previousHtml。
         * 主键改成 uid + tid + pid 后，同一 pid 只在同一个帖子内复用。
         *
         * 老表里同一个 uid 下 pid 唯一，所以按 (uid, tid, pid) 搬数据不会产生重复行；
         * 已经被别的帖子顶掉的那些主楼无法判断归属，只能保留当前这一份。
         */
        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `cache_post_new` (" +
                            "`uid` TEXT NOT NULL, `pid` INTEGER NOT NULL, `tid` INTEGER NOT NULL, " +
                            "`page` INTEGER NOT NULL, `fid` INTEGER NOT NULL, `author` TEXT, " +
                            "`authorId` INTEGER NOT NULL, `lou` INTEGER NOT NULL, `subject` TEXT, `vote` TEXT, " +
                            "`score` INTEGER NOT NULL, `postDate` TEXT, `signature` TEXT, `alterInfo` TEXT, " +
                            "`formatHtml` TEXT, `rawContent` TEXT, `clientModel` TEXT, `isBlocked` INTEGER NOT NULL, " +
                            "`isAnonymous` INTEGER NOT NULL, `isMuted` INTEGER NOT NULL, `muteTime` TEXT, " +
                            "`isNuked` INTEGER NOT NULL, `isThreadAuthor` INTEGER NOT NULL, `postCount` TEXT, " +
                            "`reputation` REAL NOT NULL, `memberGroup` TEXT, `avatarUrl` TEXT, " +
                            "`imageUrlListJson` TEXT, `isComment` INTEGER NOT NULL, `commentsJson` TEXT, " +
                            "`attachInfoJson` TEXT, `previousHtml` TEXT, `previousRawContent` TEXT, " +
                            "`remoteDeleted` INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(`uid`, `tid`, `pid`))"
                )
                db.execSQL(
                    "INSERT OR REPLACE INTO `cache_post_new` (" +
                            "`uid`, `pid`, `tid`, `page`, `fid`, `author`, `authorId`, `lou`, `subject`, `vote`, " +
                            "`score`, `postDate`, `signature`, `alterInfo`, `formatHtml`, `rawContent`, " +
                            "`clientModel`, `isBlocked`, `isAnonymous`, `isMuted`, `muteTime`, `isNuked`, " +
                            "`isThreadAuthor`, `postCount`, `reputation`, `memberGroup`, `avatarUrl`, " +
                            "`imageUrlListJson`, `isComment`, `commentsJson`, `attachInfoJson`, `previousHtml`, " +
                            "`previousRawContent`, `remoteDeleted`) " +
                            "SELECT `uid`, `pid`, `tid`, `page`, `fid`, `author`, `authorId`, `lou`, " +
                            "`subject`, `vote`, `score`, `postDate`, `signature`, `alterInfo`, `formatHtml`, " +
                            "`rawContent`, `clientModel`, `isBlocked`, `isAnonymous`, `isMuted`, `muteTime`, " +
                            "`isNuked`, `isThreadAuthor`, `postCount`, `reputation`, `memberGroup`, `avatarUrl`, " +
                            "`imageUrlListJson`, `isComment`, `commentsJson`, `attachInfoJson`, `previousHtml`, " +
                            "`previousRawContent`, `remoteDeleted` FROM `cache_post`"
                )
                db.execSQL("DROP TABLE `cache_post`")
                db.execSQL("ALTER TABLE `cache_post_new` RENAME TO `cache_post`")
                // 主楼（pid = 0）的「变更前」快照是旧主键串行的产物：别的帖子的主楼被当成
                // 这一楼的历史正文存了下来，界面上会显示成「原数据」其实是另一帖的正文。
                // 正文本身按 tid 搬过来、归属正确，只把这类快照清掉。
                db.execSQL("UPDATE `cache_post` SET previousHtml = NULL, previousRawContent = NULL WHERE pid = 0")
            }
        }

        /**
         * 6→7：给缓存加上「和云端对账」需要的字段。
         *
         * 全部是 ADD COLUMN，不动旧数据：
         * - cache_topic 记下服务端的楼层位置总数 / lastmodify / lastpost / 页容量 / 最近核对时间，
         *   点开缓存帖时只请求第 1 页就能判断「有没有新楼、有没有新回复、整帖有没有被改过」
         * - cache_page 记下这一页的 lou 区间、应有条数、实收条数、核对时间，
         *   删除判定按 lou 区间缺口做，不再依赖「本页满 20 条」这个不可靠前提
         * - cache_post 记下正文的归一化哈希与核对时间，正文变更只比哈希，不再比渲染后的 HTML
         *
         * 老数据没有基线：remoteRows / lastModify / lastPost / contentHash 都是默认值 0 / NULL，
         * 首次核对时按「建立基线」处理，不弹「有更新」，避免升级后每帖都提示一次。
         */
        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE cache_topic ADD COLUMN remoteRows INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE cache_topic ADD COLUMN remoteLastModify INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE cache_topic ADD COLUMN remoteLastPost INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE cache_topic ADD COLUMN pageCapacity INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE cache_topic ADD COLUMN lastCheckedAt INTEGER NOT NULL DEFAULT 0")

                db.execSQL("ALTER TABLE cache_page ADD COLUMN louStart INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE cache_page ADD COLUMN louEnd INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE cache_page ADD COLUMN expectedCount INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE cache_page ADD COLUMN returnedCount INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE cache_page ADD COLUMN verifiedAt INTEGER NOT NULL DEFAULT 0")

                db.execSQL("ALTER TABLE cache_post ADD COLUMN contentHash TEXT")
                db.execSQL("ALTER TABLE cache_post ADD COLUMN verifiedAt INTEGER NOT NULL DEFAULT 0")
            }
        }

        /**
         * 7→8：cache_post 的 reputation 改成可空。
         *
         * 匿名楼与资料缺失的占位用户在 __U 里不带 rvrc，服务端本来就没给威望，之前用 0f 兜底，
         * 落库后与"真的 0 威望"再也分不开。改成可空后 null 表示没拿到，界面显示「未知」。
         *
         * SQLite 不支持改列的可空性，只能重建表。旧数据里这一列都是实数（老代码没写过 null），
         * 搬过来仍然是数字，升级后不会把已有的威望误显示成「未知」。
         */
        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `cache_post_new` (" +
                            "`uid` TEXT NOT NULL, `pid` INTEGER NOT NULL, `tid` INTEGER NOT NULL, " +
                            "`page` INTEGER NOT NULL, `fid` INTEGER NOT NULL, `author` TEXT, " +
                            "`authorId` INTEGER NOT NULL, `lou` INTEGER NOT NULL, `subject` TEXT, `vote` TEXT, " +
                            "`score` INTEGER NOT NULL, `postDate` TEXT, `signature` TEXT, `alterInfo` TEXT, " +
                            "`formatHtml` TEXT, `rawContent` TEXT, `clientModel` TEXT, `isBlocked` INTEGER NOT NULL, " +
                            "`isAnonymous` INTEGER NOT NULL, `isMuted` INTEGER NOT NULL, `muteTime` TEXT, " +
                            "`isNuked` INTEGER NOT NULL, `isThreadAuthor` INTEGER NOT NULL, `postCount` TEXT, " +
                            "`reputation` REAL, `memberGroup` TEXT, `avatarUrl` TEXT, " +
                            "`imageUrlListJson` TEXT, `isComment` INTEGER NOT NULL, `commentsJson` TEXT, " +
                            "`attachInfoJson` TEXT, `previousHtml` TEXT, `previousRawContent` TEXT, " +
                            "`remoteDeleted` INTEGER NOT NULL DEFAULT 0, `contentHash` TEXT, " +
                            "`verifiedAt` INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(`uid`, `tid`, `pid`))"
                )
                db.execSQL(
                    "INSERT OR REPLACE INTO `cache_post_new` (" +
                            "`uid`, `pid`, `tid`, `page`, `fid`, `author`, `authorId`, `lou`, `subject`, `vote`, " +
                            "`score`, `postDate`, `signature`, `alterInfo`, `formatHtml`, `rawContent`, " +
                            "`clientModel`, `isBlocked`, `isAnonymous`, `isMuted`, `muteTime`, `isNuked`, " +
                            "`isThreadAuthor`, `postCount`, `reputation`, `memberGroup`, `avatarUrl`, " +
                            "`imageUrlListJson`, `isComment`, `commentsJson`, `attachInfoJson`, `previousHtml`, " +
                            "`previousRawContent`, `remoteDeleted`, `contentHash`, `verifiedAt`) " +
                            "SELECT `uid`, `pid`, `tid`, `page`, `fid`, `author`, `authorId`, `lou`, " +
                            "`subject`, `vote`, `score`, `postDate`, `signature`, `alterInfo`, `formatHtml`, " +
                            "`rawContent`, `clientModel`, `isBlocked`, `isAnonymous`, `isMuted`, `muteTime`, " +
                            "`isNuked`, `isThreadAuthor`, `postCount`, `reputation`, `memberGroup`, `avatarUrl`, " +
                            "`imageUrlListJson`, `isComment`, `commentsJson`, `attachInfoJson`, `previousHtml`, " +
                            "`previousRawContent`, `remoteDeleted`, `contentHash`, `verifiedAt` FROM `cache_post`"
                )
                db.execSQL("DROP TABLE `cache_post`")
                db.execSQL("ALTER TABLE `cache_post_new` RENAME TO `cache_post`")

                // 老版本把"没拿到威望"兜底成 0f 落库，凡是服务端没给 rvrc 的楼，存下来的都是这个假 0。
                // 匿名楼（__U 里本来就不带 rvrc）与资料缺失的占位用户（author 形如 UID:123）都属于这类，
                // 它们的 0 不代表任何真实威望，统一置 NULL，升级后才显示「未知」而不是「0.0」。
                // 真实用户即使威望就是 0，isAnonymous 为 0、author 也不是 UID: 形式，不会被误清。
                db.execSQL("UPDATE `cache_post` SET `reputation` = NULL WHERE `isAnonymous` = 1")
                db.execSQL(
                    "UPDATE `cache_post` SET `reputation` = NULL " +
                            "WHERE `author` LIKE 'UID:%' AND (`memberGroup` IS NULL OR `memberGroup` = '')"
                )

                // 备注：1.1.3 存下的 formatHtml 确实缺附件区块、attachInfoJson 也带 http://null/ 坏地址，
                // 但不需要在这里清表——进帖首次加载（ArticleListPresenter#startLoad 的 enterLoad 分支）
                // 会缓存与网络并行，网络结果经 CacheEntityMerger#mergePost 以「新值非空即采用」的规则
                // 覆盖掉旧的 formatHtml / attachInfoJson，老帖自然修正。刷新（loadPage）同样走网络。
                // 曾试过直接 DELETE 两张表，代价是老用户离线内容全部失效，已撤回。
            }
        }

        /**
         * 8→9：cache_post 加一列热点回复。
         *
         * 这块内容是服务端随 0 楼一起下发的，没有单独接口可以再取，所以必须随楼层落库，
         * 否则「网络加载 → 有」「切页回来读缓存 → 没有」，同一帖前后不一致。
         *
         * 纯 ADD COLUMN，不动旧数据；老帖子这一列是 NULL，表现和升级前一样（不显示），
         * 下次进帖走网络时自然补上。
         */
        private val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `cache_post` ADD COLUMN `hotRepliesJson` TEXT")
            }
        }

        /**
         * 9→10：新增浏览历史表。
         *
         * 浏览历史从 SharedPreferences 搬进这个库：条数不再有 40 条上限，能按账号隔离，
         * 也能被「缓存管理」统一统计和清理。老的 SP 数据不在这里搬——迁移放在
         * TopicHistoryManager 首次加载时做，因为迁移要读 SharedPreferences，而 Migration
         * 只拿得到 SupportSQLiteDatabase，拿不到 Context。
         *
         * 纯建表，不动缓存数据；老版本没有这张表，升级后历史列表第一次打开时由管理器灌入。
         */
        private val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `topic_history` (" +
                            "`uid` TEXT NOT NULL, `tid` INTEGER NOT NULL, `subject` TEXT, `author` TEXT, " +
                            "`authorId` INTEGER NOT NULL, `fid` INTEGER NOT NULL, `replies` INTEGER NOT NULL, " +
                            "`lastPoster` TEXT, `postDate` INTEGER NOT NULL, `board` TEXT, `titleFont` TEXT, " +
                            "`type` INTEGER NOT NULL, `topicMisc` TEXT, `page` INTEGER NOT NULL, " +
                            "`visitedAt` INTEGER NOT NULL, PRIMARY KEY(`uid`, `tid`))"
                )
            }
        }

        /**
         * 10→11：楼层表增加图片尺寸表。
         *
         * 纯加列、不动旧数据：老楼层这一列为 NULL，含义是「还不知道尺寸」，
         * 渲染时照旧等 Glide 把 intrinsic 尺寸回来，之后再加载完成时会自己补写进来。
         * 不填默认值、更不填 "{}" 或 "0,0"——那会让「没量过」变成「量出来是 0」。
         */
        private val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `cache_post` ADD COLUMN `imageSizesJson` TEXT")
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
                        ).addMigrations(
                            MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5,
                            MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9,
                            MIGRATION_9_10, MIGRATION_10_11
                        )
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
