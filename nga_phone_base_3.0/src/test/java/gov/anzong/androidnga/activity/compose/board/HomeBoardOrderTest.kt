package gov.anzong.androidnga.activity.compose.board

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 收藏板块排序规则。
 *
 * 重点用例是 [duplicatedOrderIdNeitherDuplicatesNorLosesItems]：老实现遇到 orderIds
 * 里出现重复 id 时，会算出比原列表更长的结果，然后被 `size != children.size`
 * 判成"没变化"直接 return，拖动排序静默失效。这条规则现在由纯函数保证。
 */
class HomeBoardOrderTest {

    private class Node(val id: String)

    private fun nodes(vararg ids: String): List<Node> = ids.map { Node(it) }

    private fun List<Node>.ids(): List<String> = map { it.id }

    @Test
    fun reordersByGivenOrder() {
        val items = nodes("a", "b", "c")
        val result = HomeBoardOrder.resolve(items, { it.id }, listOf("c", "a", "b"))
        assertEquals(listOf("c", "a", "b"), result.ids())
    }

    @Test
    fun duplicatedOrderIdNeitherDuplicatesNorLosesItems() {
        val items = nodes("a", "b", "c")
        val result = HomeBoardOrder.resolve(items, { it.id }, listOf("c", "c", "c", "a"))
        assertEquals(listOf("c", "a", "b"), result.ids())
        assertEquals(items.size, result.size)
    }

    @Test
    fun unknownIdInOrderIsIgnored() {
        val items = nodes("a", "b", "c")
        val result = HomeBoardOrder.resolve(items, { it.id }, listOf("ghost", "b"))
        assertEquals(listOf("b", "a", "c"), result.ids())
    }

    @Test
    fun itemsMissingFromOrderAreAppendedInOriginalOrder() {
        val items = nodes("a", "b", "c", "d")
        val result = HomeBoardOrder.resolve(items, { it.id }, listOf("d", "a"))
        assertEquals(listOf("d", "a", "b", "c"), result.ids())
    }

    @Test
    fun emptyOrderKeepsOriginalList() {
        val items = nodes("a", "b")
        val result = HomeBoardOrder.resolve(items, { it.id }, emptyList())
        assertEquals(listOf("a", "b"), result.ids())
    }

    @Test
    fun emptyItemsStaysEmpty() {
        val result = HomeBoardOrder.resolve(emptyList<Node>(), { it.id }, listOf("a"))
        assertEquals(emptyList<String>(), result.ids())
    }

    @Test
    fun allUnknownIdsKeepsOriginalOrder() {
        val items = nodes("a", "b", "c")
        val result = HomeBoardOrder.resolve(items, { it.id }, listOf("x", "y"))
        assertEquals(listOf("a", "b", "c"), result.ids())
    }
}
