package gov.anzong.androidnga.activity.compose.board

import android.content.Context
import com.alibaba.fastjson2.JSON
import com.justwen.androidnga.base.network.retrofit.RetrofitHelper
import com.justwen.androidnga.base.network.retrofit.awaitString
import gov.anzong.androidnga.Utils
import gov.anzong.androidnga.account.AccountDataScope
import gov.anzong.androidnga.activity.compose.board.ForumBoardViewModel.BOARD_REMOTE_REQUEST_TIME_KEY
import gov.anzong.androidnga.activity.compose.board.data.ForumsListBean
import gov.anzong.androidnga.base.util.PreferenceUtils
import gov.anzong.androidnga.base.utils.Files
import gov.anzong.androidnga.common.util.LogUtils
import gov.anzong.androidnga.core.board.data.BoardEntity
import java.io.File

object ForumBoardRepository {

    private const val BOARD_FILE_NAME = "board_list.json"

    private const val BOARD_BOOKMARK_FILE_NAME = "board_bookmark.json"

    private const val BOARD_REMOTE_FILE_NAME = "board_list_remote.json"

    private const val FORUM_URL: String = "app_api.php?__lib=home&__act=category"

    private const val BOARD_LOCAL_VERSION_CURRENT = 6

    private const val BOARD_LOCAL_VERSION_KEY = "board_local_version"

    fun loadLocalBoardList(context: Context): MutableList<BoardEntity> {
        val boardJson: String
        val fileName = BOARD_FILE_NAME
        val dataFile = File(context.filesDir, fileName)

        // 诊断（样本收集期保留）：在版本自检/删除之前记录持久化文件原文与结构，
        // 用于确认「顶层板块 children 为 null」是否来自历史版本写平的 board_list.json。
        dumpLocalBoardDiag(context, dataFile)

        checkLocalDataVersion(dataFile)

        boardJson = if (!dataFile.exists()) {
            Files.readAssetString(context, fileName)
        } else {
            Files.readFile(dataFile)
        }
        val boardList: MutableList<BoardEntity> = JSON.parseArray(
            boardJson, BoardEntity::class.java
        )
        // board_list.json 只应保存普通板块。历史版本把「我的收藏」节点一起写了进来，
        // 启动时它会被当成一个额外的顶层板块，导致界面上出现两个「我的收藏」，
        // 且这个空壳节点里没有任何条目。这里剔除并顺手把脏文件写回干净版本。
        val cleanedList = boardList.filterNot { it.type == BoardEntity.BoardType.BOOKMARK }
        if (cleanedList.size != boardList.size) {
            runCatching { Files.writeFile(dataFile, JSON.toJSONString(cleanedList)) }
        }
        return cleanedList.toMutableList()
    }

    /**
     * 诊断：把本地持久化的 board_list.json 原文与结构落盘。
     * 记录顶层条目数量、每条的 type/children，用来判定「切 tab 崩溃」是否由历史版本写平的列表引起。
     * 只在可调试构建启用，release 包不写这类文件。
     */
    private fun dumpLocalBoardDiag(context: Context, file: File) {
        if (!RetrofitHelper.isNetDiagEnabled()) {
            return
        }
        try {
            val diagDir = File(context.getExternalFilesDir(null), "diag")
            if (!diagDir.exists() && !diagDir.mkdirs()) {
                return
            }
            val now = System.currentTimeMillis()
            val stamp = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
                .format(java.util.Date(now))
            val sb = StringBuilder()
            sb.append("time=").append(stamp).append('\n')
            sb.append("file=").append(file.absolutePath).append('\n')
            sb.append("exists=").append(file.exists()).append('\n')
            if (file.exists()) {
                sb.append("size=").append(file.length()).append('\n')
                val raw = runCatching { Files.readFile(file) }.getOrNull()
                sb.append("len=").append(raw?.length ?: -1).append('\n')
                val list = raw?.let {
                    runCatching { JSON.parseArray(it, BoardEntity::class.java) }.getOrNull()
                }
                sb.append("topLevel=").append(list?.size ?: -1).append('\n')
                list?.forEachIndexed { index, board ->
                    val name = runCatching { board.name }.getOrElse { "<uninit>" }
                    sb.append("  [").append(index).append("] name=").append(name)
                        .append(" type=").append(board.type)
                        .append(" fid=").append(board.fid)
                        .append(" stid=").append(board.stid)
                        .append(" children=").append(board.children?.size ?: "NULL")
                        .append('\n')
                }
                sb.append("---RAW---\n").append(raw ?: "null")
            }
            Files.writeFile(File(diagDir, "boardlist_" + now + ".txt"), sb.toString())
            val files = diagDir.listFiles { _, n -> n.startsWith("boardlist_") }
            if (files != null && files.size > 10) {
                files.sortBy { it.lastModified() }
                for (i in 0 until files.size - 10) {
                    files[i].delete()
                }
            }
        } catch (ignore: Throwable) {
        }
    }

    private fun checkLocalDataVersion(file: File) {
        val currentVersion =
            PreferenceUtils.getData(BOARD_LOCAL_VERSION_KEY, BOARD_LOCAL_VERSION_CURRENT)
        if (currentVersion != BOARD_LOCAL_VERSION_CURRENT) {
            PreferenceUtils.putData(BOARD_LOCAL_VERSION_KEY, BOARD_LOCAL_VERSION_CURRENT)
            PreferenceUtils.putData(BOARD_REMOTE_REQUEST_TIME_KEY, 0L)
            if (file.exists()) {
                Files.delete(file)
            }
        }
    }

    fun loadBookmarkBoardList(context: Context): BoardEntity {
        val dataFile = bookmarkFile(context)

        val bookmarkBoard = BoardEntity().apply {
            id = "bookmark"
            name = "我的收藏"
            type = BoardEntity.BoardType.BOOKMARK
            children = mutableListOf()
        }
        if (!dataFile.exists()) {
            return bookmarkBoard
        }
        // 旧实现是非原子的整体重写，写到一半被杀会留下半截 JSON。
        // 这里解析失败不再向外抛（否则启动直接崩），把坏文件改名留证，按空收藏降级。
        val boardList = runCatching {
            JSON.parseArray(Files.readFile(dataFile), BoardEntity::class.java)
        }.getOrNull()
        if (boardList == null) {
            LogUtils.e("ForumBoardRepository", dataFile.name + " 解析失败，已降级为空收藏")
            runCatching {
                dataFile.renameTo(
                    File(context.filesDir, dataFile.name + ".corrupt." + System.currentTimeMillis())
                )
            }
            return bookmarkBoard
        }
        bookmarkBoard.children!!.addAll(boardList)
        return bookmarkBoard
    }

    fun writeBookmarkBoard(
        context: Context,
        boardList: List<BoardEntity>,
        scopeKey: String = AccountDataScope.currentScopeKey()
    ): Boolean {
        return try {
            val boardJson = JSON.toJSONString(boardList)
            val dataFile = File(context.filesDir, bookmarkFileName(scopeKey))
            // 收藏顺序完全依赖这个数组的行序，写坏一次就等于顺序全丢，必须原子写
            Files.writeFileAtomic(dataFile, boardJson)
            true
        } catch (e: Exception) {
            LogUtils.e("ForumBoardRepository", "writeBookmarkBoard: ${e.message}")
            false
        }
    }

    private fun bookmarkFileName(scopeKey: String): String {
        return BOARD_BOOKMARK_FILE_NAME.removeSuffix(".json") + "_" + scopeKey + ".json"
    }

    /**
     * 当前账号的收藏文件。老版本只有一个全局 board_bookmark.json，
     * 升级后只迁移给启动时的活动账号；其他账号从空收藏开始。
     */
    private fun bookmarkFile(context: Context): File {
        val file = File(context.filesDir, bookmarkFileName(AccountDataScope.currentScopeKey()))
        if (file.exists() || !AccountDataScope.isLegacyAccount()) {
            return file
        }
        val legacy = File(context.filesDir, BOARD_BOOKMARK_FILE_NAME)
        if (!legacy.exists()) {
            return file
        }
        if (!legacy.renameTo(file)) {
            runCatching { legacy.copyTo(file, overwrite = true) }
        }
        return file
    }


    fun writeLocalBoardList(context: Context, boardList: List<BoardEntity>): Boolean {
        return try {
            val boardJson = JSON.toJSONString(boardList)
            val dataFile = File(context.filesDir, BOARD_FILE_NAME)
            Files.writeFileAtomic(dataFile, boardJson)
            PreferenceUtils.putData(BOARD_LOCAL_VERSION_KEY, BOARD_LOCAL_VERSION_CURRENT)
            true
        } catch (e: Exception) {
            LogUtils.e("ForumBoardRepository", "writeLocalBoardList: ${e.message}")
            false
        }
    }

    suspend fun requestRemoteBoardList(context: Context): ForumsListBean? {
        try {
            val url = Utils.getNGAHost() + FORUM_URL
            val result = RetrofitHelper.getInstance().serviceKt.getString(url).awaitString()
            val bean = JSON.parseObject(result, ForumsListBean::class.java)
            if (bean != null && writeRemoteBoardList(context, result)) {
                // 返回刚成功写入本地的那份对象，不再立刻读文件。
                return bean
            }
            return null
        }  catch (e: Exception) {
            // 诊断（样本收集期保留）：保留完整栈，便于定位是签名被裁还是业务异常
            LogUtils.e("ForumBoardRepository", "requestRemoteBoardList: ${e.message}\n${android.util.Log.getStackTraceString(e)}")
            return null
        }
    }

    fun loadRemoteBoardList(context: Context): ForumsListBean? {
        val fileName = BOARD_REMOTE_FILE_NAME
        val dataFile = File(context.filesDir, fileName)

        if (!dataFile.exists()) {
            return null
        }
        val result = Files.readFile(dataFile)
        return JSON.parseObject(result, ForumsListBean::class.java)
    }

    private fun writeRemoteBoardList(context: Context, boardJson: String): Boolean {
        return try {
            val dataFile = File(context.filesDir, BOARD_REMOTE_FILE_NAME)
            Files.writeFileAtomic(dataFile, boardJson)
            PreferenceUtils.putData(BOARD_LOCAL_VERSION_KEY, BOARD_LOCAL_VERSION_CURRENT)
            true
        } catch (e: Exception) {
            LogUtils.e("ForumBoardRepository", "writeRemoteBoardList: ${e.message}")
            false
        }
    }

}