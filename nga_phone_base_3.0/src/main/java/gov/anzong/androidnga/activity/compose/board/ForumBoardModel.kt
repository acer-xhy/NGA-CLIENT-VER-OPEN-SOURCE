package gov.anzong.androidnga.activity.compose.board

import com.alibaba.fastjson2.JSON
import gov.anzong.androidnga.account.AccountDataScope
import gov.anzong.androidnga.base.util.ContextUtils
import gov.anzong.androidnga.base.util.PreferenceUtils
import gov.anzong.androidnga.base.utils.ThreadProvider
import gov.anzong.androidnga.common.PreferenceKey
import gov.anzong.androidnga.core.board.data.Board
import gov.anzong.androidnga.core.board.data.BoardEntity
import java.util.Collections

class ForumBoardModel {

    companion object{
        const val ICON_URL_DEFAULT = "http://img4.nga.cn/ngabbs/nga_classic/f/app/"
    }

    private val boardList: MutableList<BoardEntity> = mutableListOf()

    private val boardMap: HashMap<String, BoardEntity> = HashMap()

    private val localBoardList: MutableList<BoardEntity>

    val bookmarkBoard: BoardEntity

    private var iconUrl: String = ""

    private var iconUrlStid: String = ""

    init {
        val context = ContextUtils.getContext()
        bookmarkBoard = ForumBoardRepository.loadBookmarkBoardList(context)
        localBoardList = ForumBoardRepository.loadLocalBoardList(context)
        boardList.add(bookmarkBoard)
        boardList.addAll(localBoardList)
        initIconUrlHost()
        boardList.forEach {
            initBoardMap(it, null)
        }
        transferBookmarkBoards()
    }

    private fun initIconUrlHost() {
        val baseUrl = PreferenceUtils.getData(PreferenceKey.BOARD_ICON_URL, ICON_URL_DEFAULT)
        iconUrl = "$baseUrl%s.png"
        iconUrlStid = baseUrl.replace("/ngabbs/nga_classic/f/app/", "/proxy/cache_attach/ficon/") + "%sv.png"
    }

    private fun initIconUrl(boardEntity: BoardEntity) {
        if (boardEntity.stid != 0) {
            boardEntity.iconUrl = String.format(iconUrlStid, boardEntity.stid)
        } else if (boardEntity.fid != 0) {
            boardEntity.iconUrl = String.format(iconUrl, boardEntity.fid)
        }
    }

    private fun initBoardMap(boardEntity: BoardEntity, parent: BoardEntity? = null) {
        with(boardEntity) {
            parentId = parent?.id
            id = generateBoardId(fid, stid, parentId) ?: id
        }
        boardMap[boardEntity.id] = boardEntity
        initIconUrl(boardEntity)
        boardEntity.children?.let {
            it.forEach { data ->
                initBoardMap(data, boardEntity)
            }
        }
    }

    private fun transferBookmarkBoards() {
        // 旧版全局收藏只归给启动时的活动账号，不能顺手灌进新登录的小号
        if (!AccountDataScope.isLegacyAccount()) {
            return
        }
        if (!bookmarkBoard.children.isNullOrEmpty()) {
            return
        }
        val bookmarkJson = PreferenceUtils.getData(PreferenceKey.BOOKMARK_BOARD, "")
        if (bookmarkJson.isNullOrEmpty()) {
            return
        }
        val bookmarks: List<Board> = JSON.parseArray(bookmarkJson, Board::class.java)

        bookmarks.forEach {
            val boardEntity = BoardEntity()
            boardEntity.fid = it.fid
            boardEntity.name = it.name.toString()
            if (it.stid != 0) {
                boardEntity.stid = it.stid
            }
            boardEntity.id = generateBoardId(boardEntity.fid, boardEntity.stid).toString()
            bookmarkBoard.children!!.add(boardEntity)
        }
        saveBookmarkBoard()
    }

    private fun saveBookmarkBoard() {
        val scopeKey = AccountDataScope.currentScopeKey()
        ThreadProvider.runOnSingleThread {
            ForumBoardRepository.writeBookmarkBoard(
                ContextUtils.getContext(), bookmarkBoard.children!!.toList(), scopeKey
            )
        }
    }

    /**
     * 切号后重新加载当前账号的收藏。
     * 收藏对象本身被 boardList 引用，不能重建，只能原地换 children。
     */
    fun reloadBookmarkBoard() {
        val loaded = ForumBoardRepository.loadBookmarkBoardList(ContextUtils.getContext())
        val children = bookmarkBoard.children ?: mutableListOf()
        if (bookmarkBoard.children == null) {
            bookmarkBoard.children = children
        }
        children.clear()
        children.addAll(loaded.children ?: emptyList())
    }

    fun loadBoardData(): MutableList<BoardEntity> {
        return boardList
    }

    fun addBookmarkBoard(name: String, fid: Int, stid: Int, head: String? = null): Int {
        val id = generateBoardId(fid, stid)
        val boardEntity = BoardEntity().also {
            it.fid = fid
            it.stid = stid
            it.id = id!!
            it.name = name
            it.head = head
        }
        bookmarkBoard.children?.let {
            if (!it.contains(boardEntity)) {
                it.add(boardEntity)
                saveBookmarkBoard()
                return it.size
            }
        }
        return 0
    }

    fun removeBookmarkBoard(fid: Int, stid: Int): Int {
        val id = generateBoardId(fid, stid)
        bookmarkBoard.children?.let {
            val iterator = it.iterator()
            while (iterator.hasNext()) {
                val boardEntity = iterator.next()
                if (boardEntity.id == id) {
                    iterator.remove()
                    break

                }
            }
            saveBookmarkBoard()
            return it.size
        }
        return 0
    }

    fun removeAllBookmarkBoard(): Int? {
        return bookmarkBoard.children?.let {
            it.clear()
            saveBookmarkBoard()
            return 0
        }
    }

    fun isBookmarkBoard(fid: Int, stid: Int): Boolean {
        val id = generateBoardId(fid, stid)
        bookmarkBoard.children?.let {
            it.forEach {
                if (it.id == id) {
                    return true
                }
            }
        }
        return false
    }

    private fun generateBoardId(fid: Int, stid: Int, parentId: String? = null): String? {
        var id: String? = null
        if (fid != 0) {
            id = fid.toString()
        }
        if (stid != 0) {
            id = id + "_" + stid
        }
        return id
    }

    fun swapBookmark(from: Int, to: Int) {
        val boards: List<BoardEntity> = bookmarkBoard.children!!
        if (from < to) {
            for (i in from until to) {
                Collections.swap(boards, i, i + 1)
            }
        } else {
            for (i in from downTo to + 1) {
                Collections.swap(boards, i, i - 1)
            }
        }
        saveBookmarkBoard()
    }

    /**
     * 按传入的 id 顺序重排收藏列表并落盘，供拖动排序使用。
     * 未出现在 orderIds 里的条目按原顺序补在末尾，避免并发增删时丢条目。
     */
    fun applyBookmarkOrder(orderIds: List<String>) {
        val children = bookmarkBoard.children ?: return
        if (children.size <= 1) {
            return
        }
        val byId = children.associateBy { it.id }
        val reordered = ArrayList<BoardEntity>(children.size)
        orderIds.forEach { id -> byId[id]?.let { reordered.add(it) } }
        children.forEach { if (!reordered.contains(it)) reordered.add(it) }
        if (reordered.size != children.size || reordered == children) {
            return
        }
        children.clear()
        children.addAll(reordered)
        saveBookmarkBoard()
    }

    suspend fun loadIncrementalBoardList(): List<BoardEntity> {
        val forumsListBean = ForumBoardRepository.requestRemoteBoardList(ContextUtils.getContext())
        val addChildList: MutableList<BoardEntity> = mutableListOf()
        forumsListBean?.let {
            if (!it.forum_icon_pre.isNullOrEmpty()) {
                PreferenceUtils.putData(PreferenceKey.BOARD_ICON_URL, it.forum_icon_pre)
            }
            it.result?.forEach { it ->
                if (it._id == "other" || it._id == "wow" || it._id == "company") {
                    it.groups?.forEach { it ->
                        val groupId = it.id
                        it.forums?.forEach { child ->
                            generateBoardId(child.id, child.stid)?.let { it ->
                                if (!boardMap.contains(it)) {
                                    val boardEntity = BoardEntity().apply {
                                        id = it
                                        fid = child.id
                                        stid = child.stid
                                        parentId = groupId
                                        name = child.name!!
                                    }
                                    addChildList.add(boardEntity)
                                }
                            }
                        }
                    }
                }
            }
        }
        return addChildList
    }

    fun mergeBoardList(addChildList: List<BoardEntity>) {
        initIconUrlHost()
        addChildList.forEach {
            boardMap[it.id] = it
            val parent = boardMap[it.parentId]
            parent?.children?.add(it)
        }
        boardMap.values.forEach {
            initIconUrl(it)
        }
        saveData()
    }

    private fun saveData() {
        ThreadProvider.runOnSingleThread {
            // 只能持久化「顶层板块（含 children）」的层级结构。
            // 历史实现写的是 boardMap.values（扁平化的全部板块），下次启动会被当成顶层 tab 读回，
            // 其中普通板块 children 为 null，导致切 tab 时 ForumBoardView 的 children!! 抛 NPE。
            // 另外必须排除「我的收藏」节点：它由 board_bookmark.json 单独维护，
            // 写进本地板块列表会让下次启动多出一个空的收藏 tab。
            ForumBoardRepository.writeLocalBoardList(
                ContextUtils.getContext(),
                boardList.filterNot { it.type == BoardEntity.BoardType.BOOKMARK }
            )
        }
    }

    fun getBoardName(fid: Int, stid: Int): String {
        val boardEntity = findBoard(fid, stid)
        return boardEntity?.name ?: ""
    }

    fun findBoard(fid: Int, stid: Int = 0): BoardEntity? {
        val id = generateBoardId(fid, stid)
        return boardMap[id]
    }

}