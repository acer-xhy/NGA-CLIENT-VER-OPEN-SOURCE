package gov.anzong.androidnga.db.cache

import android.content.Context
import android.content.pm.ApplicationInfo
import com.bumptech.glide.Glide
import gov.anzong.androidnga.base.util.PreferenceUtils
import sp.phone.common.UpdateChecker
import java.io.File
import java.util.Locale

/**
 * 「缓存管理」页的容量统计与清理。
 *
 * 数据库空间从 [DatabaseUsageRepository] 取（含 WAL / shm），其余按真实目录递归统计。
 * 所有方法都应在后台线程调用，尤其是打开 Room、清理磁盘缓存和 VACUUM 时。
 */
data class CacheStorageStats(
    val appCodeBytes: Long,
    val appDataBytes: Long,
    val databaseBytes: Long,
    val databaseCount: Int,
    val tableCount: Int,
    val postCacheRows: Long,
    val postCacheBytes: Long,
    /** 浏览历史条数（所有账号合计），缓存管理里单独一行展示与清理 */
    val historyRows: Long,
    val glideBytes: Long,
    /** Glide 磁盘缓存里的图片条目数，不含 journal 等索引文件 */
    val glideFileCount: Int,
    val webViewCacheBytes: Long,
    val webViewDataBytes: Long,
    val updateBytes: Long,
    val legacyBytes: Long,
    val boardBytes: Long,
    val otherBytes: Long
) {
    val appTotalBytes: Long get() = appCodeBytes + appDataBytes

    val imageBytes: Long get() = glideBytes

    val webViewBytes: Long get() = webViewCacheBytes + webViewDataBytes

    val totalBytes: Long
        get() = databaseBytes + imageBytes + webViewBytes + updateBytes + legacyBytes + boardBytes + otherBytes
}

object CacheStorageRepository {

    private const val CACHE_DB_NAME = "cache_database.db"

    private const val GLIDE_CACHE_DIR = "image_manager_disk_cache"

    /** Glide 缓存条目文件名：key 的散列加 `.分片序号`；journal 等索引文件不匹配。 */
    private val GLIDE_CACHE_ENTRY_NAME = Regex("^[0-9a-zA-Z]+\\.[0-9]+$")

    private const val LEGACY_COIL_CACHE_DIR = "image_cache"

    private const val WEBVIEW_CACHE_DIR = "WebView"

    private const val UPDATE_CACHE_DIR = "update"

    private const val APP_WEBVIEW_DIR = "app_webview"

    private const val BOARD_LIST_FILE = "board_list.json"

    private const val BOARD_REMOTE_FILE = "board_list_remote.json"

    /**
     * 与 ForumBoardViewModel 里的刷新时间键保持一致。删除版面缓存后清零，
     * 让下次进入版面列表时重新向服务器拉取。
     */
    private const val BOARD_REMOTE_REQUEST_TIME_KEY = "board_remote_request_time_v3"

    /**
     * app_webview 里属于网页资源缓存的目录。Cookie、Local Storage、Web Data 等
     * 站点数据不在这个列表里，清理时保留，避免把登录态一起清掉。
     */
    private val WEBVIEW_DATA_CACHE_PATHS = listOf(
        "Default/HTTP Cache",
        "Default/Code Cache",
        "Default/GPUCache",
        "Default/Service Worker/CacheStorage"
    )

    fun load(context: Context): CacheStorageStats {
        val appContext = context.applicationContext
        val databases = runCatching {
            DatabaseUsageRepository.load(appContext)
        }.getOrDefault(emptyList())

        val cacheDir = appContext.cacheDir
        val appInfo = appContext.applicationInfo
        val dataDir = File(appInfo.dataDir)
        val appCodeBytes = appCodeSize(appInfo)
        val appDataBytes = sizeOf(dataDir)
        val filesDir = appContext.filesDir
        val glideDir = File(cacheDir, GLIDE_CACHE_DIR)
        val webViewCacheDir = File(cacheDir, WEBVIEW_CACHE_DIR)
        val updateDir = File(cacheDir, UPDATE_CACHE_DIR)
        val appWebViewDir = File(dataDir, APP_WEBVIEW_DIR)

        val appWebViewCacheBytes = WEBVIEW_DATA_CACHE_PATHS.sumOf { path ->
            sizeOf(File(appWebViewDir, path))
        }
        val webViewCacheBytes = sizeOf(webViewCacheDir) + appWebViewCacheBytes
        // Cookie、Local Storage、Web Data、Chromium 指标文件等保留项
        val webViewDataBytes = (sizeOf(appWebViewDir) - appWebViewCacheBytes).coerceAtLeast(0L)

        val legacyBytes = sizeOf(File(dataDir, "app_awp")) +
                sizeOf(File(dataDir, "app_sogou_webview"))

        val boardBytes = sizeOf(File(filesDir, BOARD_LIST_FILE)) +
                sizeOf(File(filesDir, BOARD_REMOTE_FILE))

        // 应用 cache 目录里排除已单列的项目，剩下的才是「其他临时文件」。
        val excluded = setOf(
            glideDir.absolutePath,
            webViewCacheDir.absolutePath,
            updateDir.absolutePath
        )
        val otherBytes = (cacheDir.listFiles() ?: emptyArray()).sumOf { child ->
            if (child.absolutePath in excluded) 0L else sizeOf(child)
        }

        val cacheDb = databases.firstOrNull { it.fileName == CACHE_DB_NAME }
        val postTable = cacheDb?.tables?.firstOrNull { it.table == "cache_post" }
        val historyTable = cacheDb?.tables?.firstOrNull { it.table == "topic_history" }

        return CacheStorageStats(
            appCodeBytes = appCodeBytes,
            appDataBytes = appDataBytes,
            databaseBytes = databases.sumOf { it.fileBytes },
            databaseCount = databases.size,
            tableCount = databases.sumOf { it.tables.size },
            postCacheRows = postTable?.rows ?: 0L,
            postCacheBytes = postTable?.bytes ?: 0L,
            historyRows = historyTable?.rows ?: 0L,
            glideBytes = sizeOf(glideDir),
            glideFileCount = glideCacheFiles(glideDir).size,
            webViewCacheBytes = webViewCacheBytes,
            webViewDataBytes = webViewDataBytes,
            updateBytes = sizeOf(updateDir),
            legacyBytes = legacyBytes,
            boardBytes = boardBytes,
            otherBytes = otherBytes
        )
    }

    /**
     * 清空缓存库里的全部帖子数据：楼层正文、页信息、帖子索引（阅读进度挂在这张表上）一起删。
     * 账号、收藏、版面列表不在这张库里，不受影响。
     * 删除完成后执行 WAL checkpoint 与 VACUUM，让数据库文件真正缩小。
     */
    fun clearPostCache(context: Context): Boolean {
        val appContext = context.applicationContext
        val database = runCatching { CacheDatabase.getInstance() }.getOrNull() ?: return false
        val deleted = runCatching { database.cacheDao().clearAllTopicData() }.getOrNull() ?: return false
        if (deleted > 0) {
            runCatching {
                val supportDb = database.openHelper.writableDatabase
                supportDb.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
                supportDb.execSQL("VACUUM")
                supportDb.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
            }
        }
        return true
    }

    /**
     * 清空浏览历史（topic_history），**所有账号一起清**。
     *
     * 缓存管理是设备级清理，和「清理帖子数据」口径一致：不按 uid 过滤。
     * 只删历史记录，不动帖子缓存、阅读进度、收藏与账号信息。
     * 浏览历史页里的「删除全部」是另一个入口，只清当前账号，见 TopicHistoryManager。
     */
    fun clearTopicHistory(context: Context): Boolean {
        val database = runCatching { CacheDatabase.getInstance() }.getOrNull() ?: return false
        return runCatching { database.topicHistoryDao().clearAllHistory() }.isSuccess
    }

    /** Glide 磁盘缓存：帖子/回复头像、抽屉/账号/资料头像、版面图标、图片查看器与保存原图。 */
    fun clearGlideCache(context: Context): Boolean {
        return runCatching {
            Glide.get(context.applicationContext).clearDiskCache()
        }.isSuccess
    }

    /**
     * Glide 磁盘缓存里的图片条目，按最近修改倒序。
     *
     * <p>每条缓存是「key 的散列 + 分片序号」形式的文件，内容就是编码后的图片字节，
     * 可以直接解码预览；目录里的 journal 是缓存索引，不属于图片条目，这里过滤掉。
     */
    fun listGlideCacheFiles(context: Context): List<File> {
        val dir = File(context.applicationContext.cacheDir, GLIDE_CACHE_DIR)
        return glideCacheFiles(dir)
    }

    /**
     * 删除指定的缓存条目文件，返回真正删掉的条数。
     *
     * <p>Glide 的 journal 在下次启动时才会和实际文件对齐：当前进程里它仍记着这些条目，
     * 读取时发现文件缺失会当作未命中重新下载，缓存总量也会在 evict 时自行修正，
     * 因此这里不做额外的索引改写。调用方应在主线程清一次 Glide 内存缓存，
     * 否则已删除的图片仍会从内存里显示。
     */
    fun deleteGlideCacheFiles(files: List<File>): Int {
        var deleted = 0
        files.forEach { file ->
            if (runCatching { file.delete() }.getOrDefault(false)) {
                deleted++
            }
        }
        return deleted
    }

    private fun glideCacheFiles(dir: File): List<File> {
        if (!dir.isDirectory) {
            return emptyList()
        }
        return (dir.listFiles() ?: emptyArray())
            .filter { it.isFile && GLIDE_CACHE_ENTRY_NAME.matches(it.name) }
            .sortedByDescending { it.lastModified() }
    }

    /**
     * 清理图片缓存。Glide 的 clearMemory 只能在主线程调用，由界面层在切到后台线程前处理；
     * 这里只负责磁盘。清理后再次打开对应页面会从网络重新加载。
     */
    fun clearImageCaches(context: Context): Boolean {
        return clearGlideCache(context)
    }

    /** 旧版 Coil 留下的 image_cache 目录，迁移到全 Glide 后删除，避免继续占用空间。 */
    fun clearLegacyCoilCache(context: Context) {
        runCatching {
            File(context.applicationContext.cacheDir, LEGACY_COIL_CACHE_DIR).deleteRecursively()
        }
    }

    /**
     * WebView 网页缓存。只删 HTTP/代码/GPU 等资源缓存目录，保留 app_webview 下的
     * Cookie、Local Storage、Web Data 等站点数据，因此不会清掉网页登录态。
     */
    fun clearWebViewCacheFiles(context: Context) {
        val appContext = context.applicationContext
        val cacheDir = appContext.cacheDir
        val dataDir = File(appContext.applicationInfo.dataDir)
        runCatching { File(cacheDir, WEBVIEW_CACHE_DIR).deleteRecursively() }
        WEBVIEW_DATA_CACHE_PATHS.forEach { path ->
            runCatching { File(File(dataDir, APP_WEBVIEW_DIR), path).deleteRecursively() }
        }
    }

    /** 旧版 awp / sogou 网页内核留下的缓存目录，当前版本已经不再使用。 */
    fun clearLegacyCache(context: Context) {
        val dataDir = File(context.applicationContext.applicationInfo.dataDir)
        listOf("app_awp", "app_sogou_webview").forEach { name ->
            runCatching { File(dataDir, name).deleteRecursively() }
        }
    }

    /**
     * 版面列表的本地与远端合并结果。删除后下次进入版面列表会从 assets 和服务器
     * 重新获取；版面收藏、账号和浏览历史不受影响。
     */
    fun clearBoardListCache(context: Context) {
        val appContext = context.applicationContext
        val filesDir = appContext.filesDir
        runCatching { File(filesDir, BOARD_LIST_FILE).delete() }
        runCatching { File(filesDir, BOARD_REMOTE_FILE).delete() }
        runCatching { PreferenceUtils.putData(BOARD_REMOTE_REQUEST_TIME_KEY, 0L) }
    }

    /**
     * 应用 cache 目录里未单列的临时文件。保留图片缓存、WebView 缓存和更新包，
     * 其余由系统/ART 生成的缓存（如 oat_primary）都可以重新生成。
     */
    fun clearOtherCache(context: Context) {
        val cacheDir = context.applicationContext.cacheDir
        val excluded = setOf(
            File(cacheDir, GLIDE_CACHE_DIR).absolutePath,
            File(cacheDir, WEBVIEW_CACHE_DIR).absolutePath,
            File(cacheDir, UPDATE_CACHE_DIR).absolutePath
        )
        cacheDir.listFiles()?.forEach { child ->
            if (child.absolutePath !in excluded) {
                runCatching { child.deleteRecursively() }
            }
        }
    }

    fun clearUpdateCache(context: Context) {
        UpdateChecker.clearCache(context.applicationContext)
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024) {
            return "$bytes B"
        }
        if (bytes < 1024L * 1024) {
            return String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        }
        if (bytes < 1024L * 1024 * 1024) {
            return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        }
        return String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
    }

    private fun appCodeSize(appInfo: ApplicationInfo): Long {
        // 安装包本体：base APK + App Bundle 拆分 APK + 解压出来的 native 库。
        val apkBytes = (listOf(appInfo.sourceDir) + appInfo.splitSourceDirs.orEmpty().toList())
            .sumOf { path -> File(path).length() }
        val nativeLibBytes = appInfo.nativeLibraryDir?.let { sizeOf(File(it)) } ?: 0L
        return apkBytes + nativeLibBytes
    }

    private fun sizeOf(file: File?): Long {
        if (file == null || !file.exists()) {
            return 0L
        }
        if (file.isFile) {
            return file.length()
        }
        return (file.listFiles() ?: emptyArray()).sumOf { sizeOf(it) }
    }
}
