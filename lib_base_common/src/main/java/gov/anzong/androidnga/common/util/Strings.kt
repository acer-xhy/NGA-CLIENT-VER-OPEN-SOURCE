package gov.anzong.androidnga.common.util

import androidx.core.net.toUri
import java.net.URLDecoder

fun String.getUrlValue(key: String): String? {
    return toUri().getQueryParameter(key)
}

fun String.getUrlIntValue(key: String): Int {
    // 链接里没有这个参数时直接当 0：以前把 null 丢给 URLDecoder.decode 会 NPE，
    // 像 read.php?pid=xxx 这种只带 pid 的楼层链接一进 ArticleListActivity 就崩。
    val value = getUrlValue(key) ?: return 0
    return URLDecoder.decode(value, "utf-8").trim().toIntOrNull() ?: 0
}