package gov.anzong.androidnga.db.cache

import com.alibaba.fastjson2.JSONObject
import com.justwen.androidnga.base.network.retrofit.RetrofitHelper
import gov.anzong.androidnga.base.util.ContextUtils
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 缓存对账的分析日志，只在可调试构建启用，release 包不写这类文件。
 *
 * 每次落库、每次「点开缓存帖检查更新」、每次逐页核对都往同一个 jsonl 追加一行，
 * 字段和 `read.php` 返回的原文一一对应，方便事后拿真机数据和抓到的响应体一起看：
 * - `__ROWS` / `__R__ROWS` / `__R__ROWS_PAGE` 到底是不是我们理解的意思
 * - `lastmodify` / `lastpost` 会不会随「改一楼正文」「删一楼」而变
 * - lou 区间缺口是不是真的只对应删除，而不对应跨页移动
 *
 * 落盘位置：应用外部目录 `cache_sync/cache_sync.jsonl`，纯文本、一行一个 JSON，
 * 不在项目目录里，也不参与打包。
 */
object CacheSyncLog {

    private const val DIR_NAME = "cache_sync"

    private const val FILE_NAME = "cache_sync.jsonl"

    private val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

    fun recordBrowse(
        tid: Int,
        page: Int,
        totalRows: Int,
        capacity: Int,
        returnedRows: Int,
        parsedRows: Int,
        rowsTrusted: Boolean,
        judgeDeletion: Boolean,
        lastModify: Int,
        lastPost: Int
    ) {
        append(
            JSONObject().apply {
                put("kind", "browse_persist")
                put("tid", tid)
                put("page", page)
                put("totalRows", totalRows)
                put("capacity", capacity)
                put("returnedRows", returnedRows)
                put("parsedRows", parsedRows)
                put("rowsTrusted", rowsTrusted)
                put("judgeDeletion", judgeDeletion)
                put("lastModify", lastModify)
                put("lastPost", lastPost)
            }
        )
    }

    /**
     * 点开缓存帖时的「有没有变化」判定。
     *
     * @param localRows 本地记的 __ROWS，0 表示还没建立基线
     * @param verdict 结论：baseline / unchanged / new_rows / modified / new_reply / gone / unreachable
     */
    fun recordCheck(
        tid: Int,
        localRows: Int,
        localLastModify: Int,
        localLastPost: Int,
        remoteRows: Int,
        remoteLastModify: Int,
        remoteLastPost: Int,
        verdict: String,
        error: String? = null
    ) {
        append(
            JSONObject().apply {
                put("kind", "cache_check")
                put("tid", tid)
                put("localRows", localRows)
                put("localLastModify", localLastModify)
                put("localLastPost", localLastPost)
                put("remoteRows", remoteRows)
                put("remoteLastModify", remoteLastModify)
                put("remoteLastPost", remoteLastPost)
                put("verdict", verdict)
                if (error != null) {
                    put("error", error)
                }
            }
        )
    }

    /**
     * 逐页核对一页的结果。
     *
     * @param missingLous 这一页区间内本次没返回的 lou（删楼/屏蔽候选）
     * @param changedLous 正文哈希变了的 lou 数
     * @param previousLous 本地已经有「原数据」快照的 lou 数
     */
    fun recordPageVerify(
        tid: Int,
        page: Int,
        louStart: Int,
        louEnd: Int,
        expectedCount: Int,
        returnedRows: Int,
        missingLous: List<Int>,
        changedLous: Int,
        previousLous: Int,
        restoredDeleted: Int
    ) {
        append(
            JSONObject().apply {
                put("kind", "page_verify")
                put("tid", tid)
                put("page", page)
                put("louStart", louStart)
                put("louEnd", louEnd)
                put("expectedCount", expectedCount)
                put("returnedRows", returnedRows)
                put("missingLous", missingLous.joinToString(","))
                put("changedLous", changedLous)
                put("previousLous", previousLous)
                put("restoredDeleted", restoredDeleted)
            }
        )
    }

    private fun append(json: JSONObject) {
        if (!RetrofitHelper.isNetDiagEnabled()) {
            return
        }
        try {
            val dir = File(ContextUtils.getContext().getExternalFilesDir(null), DIR_NAME)
            if (!dir.exists() && !dir.mkdirs()) {
                return
            }
            json.put("time", dateFormat.format(Date()))
            synchronized(CacheSyncLog) {
                File(dir, FILE_NAME).appendText(json.toJSONString() + "\n", Charsets.UTF_8)
            }
        } catch (ignore: Throwable) {
            // 分析日志写不进去不影响缓存本身
        }
    }
}
