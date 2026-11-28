package gov.anzong.androidnga.activity.compose

import com.alibaba.fastjson2.JSON
import gov.anzong.androidnga.account.AccountDataScope
import gov.anzong.androidnga.activity.compose.SearchViewModel.Companion.SEARCH_MODE_BOARD
import gov.anzong.androidnga.activity.compose.SearchViewModel.Companion.SEARCH_MODE_TOPIC
import gov.anzong.androidnga.activity.compose.SearchViewModel.Companion.SEARCH_MODE_USER
import gov.anzong.androidnga.base.util.PreferenceUtils
import gov.anzong.androidnga.common.PreferenceKey
import java.util.LinkedList

class SearchModel {

    private val topiKeyList: LinkedList<String>
        get() = readHistory(SEARCH_MODE_TOPIC)

    private val boardKeyList: LinkedList<String>
        get() = readHistory(SEARCH_MODE_BOARD)

    private val userKeyList: LinkedList<String>
        get() = readHistory(SEARCH_MODE_USER)

    private fun readHistory(searchMode: Int): LinkedList<String> {
        val baseKey = basePreferenceKey(searchMode)
        if (baseKey.isEmpty()) {
            return LinkedList()
        }
        AccountDataScope.migrateLegacyStringKey(baseKey, getPreferenceKey(searchMode))
        val localKeyList = runCatching {
            JSON.parseArray(
                PreferenceUtils.getData(getPreferenceKey(searchMode), ""),
                String::class.java
            )
        }.getOrNull() ?: emptyList()
        return if (localKeyList.size > SEARCH_KEY_MAX_COUNT) {
            LinkedList(localKeyList.subList(0, SEARCH_KEY_MAX_COUNT))
        } else {
            LinkedList(localKeyList)
        }
    }

    private fun basePreferenceKey(searchMode: Int): String {
        return when (searchMode) {
            SEARCH_MODE_USER -> PreferenceKey.KEY_SEARCH_HISTORY_USER
            SEARCH_MODE_TOPIC -> PreferenceKey.KEY_SEARCH_HISTORY_TOPIC
            SEARCH_MODE_BOARD -> PreferenceKey.KEY_SEARCH_HISTORY_BOARD
            else -> ""
        }
    }

    /** 每个账号一份搜索历史，切号后读到的是当前账号自己的词 */
    private fun getPreferenceKey(searchMode: Int): String {
        val baseKey = basePreferenceKey(searchMode)
        return if (baseKey.isEmpty()) "" else AccountDataScope.scopedKey(baseKey)
    }

    private fun getHistoryKeyList(searchMode: Int): MutableList<String> {
        return when (searchMode) {
            SEARCH_MODE_USER -> userKeyList
            SEARCH_MODE_TOPIC -> topiKeyList
            SEARCH_MODE_BOARD -> boardKeyList
            else -> LinkedList()
        }
    }

    fun getSearchHistory(searchMode: Int): List<String> {
        return getHistoryKeyList(searchMode).toList()
    }

    fun putHistory(searchMode: Int, key: String): List<String>? {
        val keyList = getHistoryKeyList(searchMode)
        if (!keyList.contains(key)) {
            keyList.add(0, key)
            if (keyList.size > SEARCH_KEY_MAX_COUNT) {
                try {
                    keyList.removeLast()
                } catch (e: Throwable) {
                    keyList.removeAt(keyList.size - 1)
                }
            }
            if (saveHistory(searchMode, keyList)) {
                return keyList.toList()
            }
            return null
        }
        return null
    }

    fun deleteHistory(searchMode: Int, key: String): List<String>? {
        val keyList = getHistoryKeyList(searchMode)
        if (keyList.remove(key)) {
            if (saveHistory(searchMode, keyList)) {
                return keyList.toList()
            }
            return null
        } else {
            return null
        }
    }

    private fun saveHistory(searchMode: Int, keyList: List<String>): Boolean {
        return PreferenceUtils.putDataSync(
            getPreferenceKey(searchMode),
            JSON.toJSONString(keyList)
        )
    }

    companion object {
        const val SEARCH_KEY_MAX_COUNT = 20
    }

}