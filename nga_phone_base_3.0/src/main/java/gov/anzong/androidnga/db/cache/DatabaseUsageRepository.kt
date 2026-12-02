package gov.anzong.androidnga.db.cache

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import gov.anzong.androidnga.db.AppDatabase
import java.io.File

/**
 * 一张表的占用。[bytesExact] 为 true 表示是 dbstat 给出的真实页大小（含索引），
 * 为 false 时只是文本列长度合计的近似值。
 */
data class TableUsage(
    val table: String,
    val rows: Long,
    val bytes: Long,
    val bytesExact: Boolean
)

/** 一个库的占用：文件合计大小 + 每张表的数据量 */
data class DatabaseUsage(
    val label: String,
    val fileName: String,
    val fileBytes: Long,
    val tables: List<TableUsage>
)

/**
 * 设置页「数据库占用」的数据来源。
 *
 * 必须在后台线程调用：Room 的 openHelper 第一次拿 readableDatabase 会触发打开/迁移。
 */
object DatabaseUsageRepository {

    private const val CACHE_DB = "cache_database.db"

    private const val ACCOUNT_DB = "app_database.db"

    private val CACHE_TABLES = listOf("cache_topic", "cache_page", "cache_post", "topic_history")

    private val ACCOUNT_TABLES = listOf("users")

    fun load(context: Context): List<DatabaseUsage> {
        val appContext = context.applicationContext
        val cacheDb = runCatching { CacheDatabase.getInstance().openHelper.readableDatabase }.getOrNull()
        val accountDb = runCatching { AppDatabase.getInstance().openHelper.readableDatabase }.getOrNull()
        return listOfNotNull(
            readDatabase(appContext, "帖子缓存库", CACHE_DB, cacheDb, CACHE_TABLES),
            readDatabase(appContext, "账号库", ACCOUNT_DB, accountDb, ACCOUNT_TABLES)
        )
    }

    private fun readDatabase(context: Context, label: String, fileName: String,
                             db: SupportSQLiteDatabase?, tables: List<String>): DatabaseUsage? {
        if (db == null) {
            return null
        }
        val fileBytes = runCatching { fileSize(context, fileName) }.getOrDefault(0L)
        // 文件还没落到 .db（只有 WAL）时，用页数 × 页大小兜底
        val pageBytes = runCatching {
            queryLong(db, "PRAGMA page_size") * queryLong(db, "PRAGMA page_count")
        }.getOrDefault(0L)
        val dbStat = runCatching { queryDbStat(db) }.getOrNull()
        val tableUsages = tables.map { table ->
            val rows = runCatching { queryLong(db, "SELECT COUNT(*) FROM $table") }.getOrDefault(0L)
            val exact = dbStat?.get(table)
            val textBytes = runCatching { queryLong(db, textBytesSql(db, table)) }.getOrDefault(0L)
            TableUsage(table, rows, exact ?: textBytes, exact != null)
        }
        return DatabaseUsage(label, fileName, maxOf(fileBytes, pageBytes), tableUsages)
    }

    /** 主库 + WAL + shm 才是这个库实际占的盘 */
    private fun fileSize(context: Context, fileName: String): Long {
        val dbFile = context.getDatabasePath(fileName)
        if (!dbFile.exists()) {
            return 0L
        }
        return listOf("", "-wal", "-shm").sumOf { suffix ->
            val file = File(dbFile.absolutePath + suffix)
            if (file.exists()) file.length() else 0L
        }
    }

    private fun queryLong(db: SupportSQLiteDatabase, sql: String): Long {
        db.query(sql).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getLong(0) else 0L
        }
    }

    /**
     * Android 自带的 sqlite 未必带 dbstat 虚拟表：能用就拿每张表的真实页大小（含索引），
     * 用不了就退回文本列长度合计。这个查询失败由调用方 runCatching 兜住。
     */
    private fun queryDbStat(db: SupportSQLiteDatabase): Map<String, Long> {
        val sizes = HashMap<String, Long>()
        db.query("SELECT name, SUM(pgsize) AS size FROM dbstat WHERE aggregate = 1").use { cursor ->
            val nameIndex = cursor.getColumnIndex("name")
            val sizeIndex = cursor.getColumnIndex("size")
            while (cursor.moveToNext()) {
                sizes[cursor.getString(nameIndex)] = cursor.getLong(sizeIndex)
            }
        }
        return sizes
    }

    /**
     * 拼一条「TEXT 列长度合计」的 SQL。列名从 PRAGMA table_info 取，
     * 避免手写列名和实体字段对不上导致运行时 SQL 报错。
     */
    private fun textBytesSql(db: SupportSQLiteDatabase, table: String): String {
        val columns = ArrayList<String>()
        db.query("PRAGMA table_info($table)").use { cursor ->
            val nameIndex = cursor.getColumnIndex("name")
            val typeIndex = cursor.getColumnIndex("type")
            while (cursor.moveToNext()) {
                val type = cursor.getString(typeIndex) ?: ""
                if (type.contains("TEXT", true) || type.contains("CHAR", true)) {
                    columns.add(cursor.getString(nameIndex))
                }
            }
        }
        if (columns.isEmpty()) {
            return "SELECT 0"
        }
        val expr = columns.joinToString("+") { "IFNULL(LENGTH($it), 0)" }
        return "SELECT SUM($expr) FROM $table"
    }
}
