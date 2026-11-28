package gov.anzong.androidnga.activity.compose.board

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.justwen.androidnga.ui.compose.widget.GlideAsyncImage
import com.justwen.androidnga.ui.compose.widget.TabLayoutWithPager
import gov.anzong.androidnga.R
import gov.anzong.androidnga.base.util.ContextUtils
import gov.anzong.androidnga.core.board.data.BoardEntity
import sp.phone.common.ApiConstants
import kotlin.math.abs


@Composable
fun ForumBoardView(forumBoardViewModel: ForumBoardViewModel) {
    val boardData by forumBoardViewModel.boardLiveData.observeAsState()
    val tabs = arrayListOf<String>()
    boardData?.let {
        it.forEach {
            tabs.add(it.name)
        }
        val initialPage = if ((forumBoardViewModel.bookmarkSizeLiveData.value ?: 0) > 0) 0 else 1
        TabLayoutWithPager(tabs = tabs, initialPage = initialPage) {
            ForumBoardContent(it, forumBoardViewModel)
        }
    }
}

@Composable
fun ForumBoardGroupView(board: BoardEntity) {
    Row(modifier = Modifier.padding(16.dp)) {
        Image(
            modifier = Modifier.size(24.dp),
            painter = painterResource(id = R.drawable.default_board_icon),
            contentDescription = "",
        )
        Text(
            modifier = Modifier.padding(start = 8.dp),
            text = board.name,
            color = colorResource(id = R.color.text_color),
        )
    }
}

@Composable
private fun ForumBoardGridItemView(
    child: BoardEntity,
    forumBoardViewModel: ForumBoardViewModel,
    highlighted: Boolean = false
) {
    val paddingValue = 4.dp
    val imageSize = 48.dp
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier
            .padding(paddingValue)
            .fillMaxWidth()
            .then(
                if (highlighted) {
                    Modifier
                        .background(Color(0x1F000000), RoundedCornerShape(10.dp))
                        .graphicsLayer {
                            scaleX = 1.06f
                            scaleY = 1.06f
                        }
                } else {
                    Modifier
                }
            )
            .clickable(enabled = !highlighted) {
                forumBoardViewModel.showTopicList(child)
            }
    ) {
        Spacer(modifier = Modifier.height(paddingValue))
        val resId = getResId(child)
        if (resId > 0) {
            Image(
                modifier = Modifier.size(imageSize),
                painter = painterResource(id = resId),
                contentDescription = ""
            )
        } else {
            val url = getResUrl(child)
            GlideAsyncImage(
                model = url,
                contentDescription = "",
                modifier = Modifier.size(imageSize),
                placeholderRes = R.drawable.default_board_icon,
                errorRes = R.drawable.default_board_icon,
                contentScale = ContentScale.Crop,
                diskCacheStrategy = DiskCacheStrategy.RESOURCE,
            )
        }
        Text(
            modifier = Modifier
                .padding(top = paddingValue, bottom = paddingValue),
            color = colorResource(id = R.color.text_color),
            text = child.name
        )
        Spacer(modifier = Modifier.height(paddingValue))
    }
}

private fun getResUrl(board: BoardEntity): String {
    return board.iconUrl
}


private fun getResId(board: BoardEntity): Int {
    if (board.stid != 0) {
        return 0
    }

    val fid = board.fid
    val resName = if (fid > 0) "p$fid" else "p_" + abs(fid)
    return ContextUtils.getResources()
        .getIdentifier(resName, "drawable", ContextUtils.getContext().packageName)
}

/**
 * 收藏页：长按分类后拖动排序，松手时按新顺序写回 board_bookmark.json。
 *
 * 拖动期间只改本地 state，让位与跟手都在内存里完成；松手才提交给 Model 落盘，
 * 避免每跨一格就写一次文件。
 */
@Composable
fun ForumBoardBookmarkContent(bookmark: BoardEntity, forumBoardViewModel: ForumBoardViewModel) {
    val bookmarkSize by forumBoardViewModel.bookmarkSizeLiveData.observeAsState()
    val maxColumn = 3
    val gridState = rememberLazyGridState()
    val itemsState = remember { mutableStateListOf<BoardEntity>() }

    // 收藏增删会改变数量，这里按持久化顺序重新同步；
    // 拖动过程中数量不变，不会打断当前手势。
    LaunchedEffect(bookmarkSize, bookmark.children?.size) {
        val source = bookmark.children.orEmpty()
        if (source.size != itemsState.size || source.map { it.id } != itemsState.map { it.id }) {
            itemsState.clear()
            itemsState.addAll(source)
        }
    }

    var draggingIndex by remember { mutableStateOf(-1) }
    var pointer by remember { mutableStateOf(Offset.Zero) }

    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Fixed(maxColumn),
        modifier = Modifier
            .fillMaxSize()
            .padding(start = 8.dp, end = 8.dp)
            .pointerInput(itemsState.size) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { offset ->
                        pointer = offset
                        draggingIndex = findDraggedIndex(gridState, itemsState.size, offset) ?: -1
                    },
                    onDrag = { change, dragAmount ->
                        if (draggingIndex >= 0) {
                            change.consume()
                            pointer += dragAmount
                            val target = findDraggedIndex(gridState, itemsState.size, pointer)
                            if (target != null && target != draggingIndex && target in itemsState.indices) {
                                val moved = itemsState.removeAt(draggingIndex)
                                itemsState.add(target, moved)
                                draggingIndex = target
                            }
                        }
                    },
                    onDragEnd = {
                        if (draggingIndex >= 0) {
                            forumBoardViewModel.applyBookmarkOrder(itemsState.map { it.id })
                        }
                        draggingIndex = -1
                    },
                    onDragCancel = {
                        draggingIndex = -1
                    }
                )
            }
    ) {
        items(itemsState.size) { index ->
            ForumBoardGridItemView(
                itemsState[index],
                forumBoardViewModel,
                highlighted = index == draggingIndex
            )
        }
        item(span = { GridItemSpan(maxColumn) }) {
            val paddingValues = WindowInsets.navigationBars.asPaddingValues()
            Spacer(modifier = Modifier.height(paddingValues.calculateBottomPadding()))
        }
    }
}

/**
 * 命中测试：把指针位置落到当前可见的格子上，返回对应的数据索引。
 * 落在末尾的占位项或空白处时返回 null。
 */
private fun findDraggedIndex(state: LazyGridState, itemCount: Int, position: Offset): Int? {
    val info = state.layoutInfo.visibleItemsInfo.firstOrNull { item ->
        item.index < itemCount &&
            position.x >= item.offset.x.toFloat() &&
            position.x <= (item.offset.x + item.size.width).toFloat() &&
            position.y >= item.offset.y.toFloat() &&
            position.y <= (item.offset.y + item.size.height).toFloat()
    }
    return info?.index
}

@Composable
fun ForumBoardContent(index: Int, forumBoardViewModel: ForumBoardViewModel) {
    val boardData = forumBoardViewModel.getBoardData(index) ?: return
    if (boardData.type == BoardEntity.BoardType.BOOKMARK) {
        ForumBoardBookmarkContent(boardData, forumBoardViewModel)
    } else {
        // 历史版本可能把扁平化列表写进 board_list.json，读回后普通板块的 children 为 null，
        // 这里不能再依赖 !!（否则切换 tab 直接 NPE 崩溃）。
        val boardList: List<BoardEntity> = boardData.children.orEmpty()
        if (boardList.isEmpty()) {
            Text(modifier = Modifier.padding(16.dp), text = "该分区暂无板块数据")
            return
        }
        val maxColumn = 3
        LazyVerticalGrid(
            columns = GridCells.Fixed(maxColumn),
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 8.dp, end = 8.dp)
        ) {
            boardList.forEach {
                if (it.type == BoardEntity.BoardType.GROUP) {
                    item(span = { GridItemSpan(maxColumn) }) {
                        ForumBoardGroupView(it)
                    }
                    it.children?.let { data ->
                        items(data.size) { index ->
                            ForumBoardGridItemView(data[index], forumBoardViewModel)
                        }
                    }
                } else {
                    item {
                        ForumBoardGridItemView(it, forumBoardViewModel)
                    }
                }
            }
            item(span = { GridItemSpan(maxColumn) }) {
                val paddingValues = WindowInsets.navigationBars.asPaddingValues()
                Spacer(modifier = Modifier.height(paddingValues.calculateBottomPadding()))
            }
        }
    }
}


