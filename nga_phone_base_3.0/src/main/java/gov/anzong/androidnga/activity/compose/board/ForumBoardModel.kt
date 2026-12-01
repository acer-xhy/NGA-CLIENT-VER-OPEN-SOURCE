package gov.anzong.androidnga.activity.compose.board

import com.alibaba.fastjson2.JSON
import com.client.androidnga.core.image.NgaImageHost
import gov.anzong.androidnga.account.AccountDataScope
import gov.anzong.androidnga.base.util.ContextUtils
import gov.anzong.androidnga.base.util.PreferenceUtils
import gov.anzong.androidnga.common.PreferenceKey
import gov.anzong.androidnga.core.board.data.Board
import gov.anzong.androidnga.core.board.data.BoardEntity
import java.util.Collections

class ForumBoardModel {

    companion object{
        const val ICON_URL_DEFAULT = NgaImageHost.ICON_BASE_URL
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
        initIconUrlHost()
        transferBookmarkBoards()
        // 必须在 initBoardMap 之前回填：initBoardMap 会按 fid/stid 重算收藏图标，
        // 若先执行，内存里 iconUrl 已非空，就看不出磁盘上缺字段了。
        hydrateBookmarkBoards()
        boardList.add(bookmarkBoard)
        boardList.addAll(localBoardList)
        boardList.forEach {
            initBoardMap(it, null)
        }
    }

    private fun initIconUrlHost() {
        val baseUrl = PreferenceUtils.getData(PreferenceKey.BOARD_ICON_URL, ICON_URL_DEFAULT)
        iconUrl = "$baseUrl%s.png"
        iconUrlStid = baseUrl.replace("/ngabbs/nga_classic/f/app/", "/proxy/cache_attach/ficon/") + "%sv.png"
    }

    private fun initIconUrl(boardEntity: BoardEntity) {
        // 持久化数据已完整时直接使用，避免每次启动用模板地址覆盖服务端下发的图标。
        if (boardEntity.iconUrl.isNotBlank()) {
            return
        }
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

    private fun saveBookmarkBoard(): Boolean {
        val context = ContextUtils.getContext()
        val scopeKey = AccountDataScope.currentScopeKey()
        val saved = ForumBoardRepository.writeBookmarkBoard(
            context, bookmarkBoard.children!!.toList(), scopeKey
        )
        // 写成功就信任当前内存对象；只有写失败才回读旧文件做回滚。
        if (!saved) {
            reloadBookmarkBoard()
        }
        return saved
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
        val source = findSourceBoard(fid, stid)
        val boardEntity = BoardEntity().also {
            it.fid = source?.fid ?: fid
            it.stid = source?.stid ?: stid
            it.id = generateBoardId(it.fid, it.stid) ?: id!!
            it.name = source?.name?.takeIf { boardName -> boardName.isNotBlank() } ?: name
            it.iconUrl = source?.iconUrl.orEmpty()
            it.head = source?.head ?: head
            it.type = BoardEntity.BoardType.BOARD
        }
        if (boardEntity.iconUrl.isBlank()) {
            initIconUrl(boardEntity)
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

    /**
     * 收藏只保存一个轻量条目，但图标和版头同样属于收藏数据。
     * 启动时从本地完整板块树回填历史收藏缺失的字段，避免旧数据继续残缺。
     */
    private fun hydrateBookmarkBoards() {
        val children = bookmarkBoard.children ?: return
        var changed = false
        children.forEach { bookmark ->
            val source = findSourceBoard(bookmark.fid, bookmark.stid) ?: return@forEach
            if (source.iconUrl.isBlank()) {
                initIconUrl(source)
            }
            if (bookmark.name.isBlank() && source.name.isNotBlank()) {
                bookmark.name = source.name
                changed = true
            }
            if (bookmark.iconUrl.isBlank() && source.iconUrl.isNotBlank()) {
                bookmark.iconUrl = source.iconUrl
                changed = true
            }
            if (bookmark.head.isNullOrBlank() && !source.head.isNullOrBlank()) {
                bookmark.head = source.head
                changed = true
            }
        }
        if (changed) {
            saveBookmarkBoard()
        }
    }

    /**
     * 只在普通板块树里找源数据。收藏节点本身也可能在 boardMap 中，
     * 不能拿它回填自己，否则空字段会一直是空的。
     */
    private fun findSourceBoard(fid: Int, stid: Int): BoardEntity? {
        if (fid == 0 && stid == 0) {
            return null
        }
        fun search(boards: List<BoardEntity>): BoardEntity? {
            for (board in boards) {
                if (board.type == BoardEntity.BoardType.BOOKMARK) {
                    continue
                }
                if (board.fid == fid && board.stid == stid) {
                    return board
                }
                board.children?.let { children ->
                    search(children)?.let { return it }
                }
            }
            return null
        }
        return search(localBoardList)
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
        val context = ContextUtils.getContext()
        // 远端结果写入本地成功后，直接用 request 返回的那份对象，不再回读文件。
        val forumsListBean = ForumBoardRepository.requestRemoteBoardList(context) ?: return emptyList()
        val addChildList: MutableList<BoardEntity> = mutableListOf()
        forumsListBean.let {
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

    private fun saveData(): Boolean {
        // 合并结果写本地；成功就继续用这份内存对象，不再整棵回读。
        val saved = ForumBoardRepository.writeLocalBoardList(
            ContextUtils.getContext(),
            boardList.filterNot { it.type == BoardEntity.BoardType.BOOKMARK }
        )
        if (!saved) {
            // 写失败时回读旧文件，避免界面继续用一份没落盘的新树。
            reloadBoardListFromLocal()
        }
        return saved
    }

    private fun reloadBoardListFromLocal() {
        val loaded = ForumBoardRepository.loadLocalBoardList(ContextUtils.getContext())
        localBoardList.clear()
        localBoardList.addAll(loaded)
        boardList.clear()
        boardList.add(bookmarkBoard)
        boardList.addAll(localBoardList)
        boardMap.clear()
        initIconUrlHost()
        boardList.forEach {
            initBoardMap(it, null)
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