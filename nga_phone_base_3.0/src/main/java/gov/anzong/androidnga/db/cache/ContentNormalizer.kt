package gov.anzong.androidnga.db.cache

import java.security.MessageDigest

/**
 * 正文比对的基准。
 *
 * 为什么不用 formatHtml 比：
 * [gov.anzong.androidnga.core.HtmlConvertFactory] 会把夜间模式、图片开关、签名、表情尺寸、
 * NGA 域名、本地黑名单全部编进渲染模板，同一个楼层换个配置渲染出来就不一样。
 * 实测同一帖 45 行「原数据」里只有 3 行是正文真的被改过，其余全是配置差异造成的误报。
 *
 * rawContent 是服务端返回的 BBCode 原文，只跟这一楼写了什么有关，是唯一可靠的比对载体。
 *
 * 归一化只处理「排版差异」，不碰 BBCode 标签本身：
 * - 换行风格统一成 \n
 * - `<br>` / `<br/>` / `<br />` 统一成 \n（见下）
 * - 行尾空白、行首尾空行去掉，连续空行压成一个
 * - 不间断空格转普通空格，零宽字符、BOM 去掉
 *
 * 为什么要把 <br> 拉进来：同一条 BBCode 原文，网页通道回的是 \n，App 通道（__output=8&v2）
 * 回的是 <br/>，两边内容一个字都不差却会被判成「改过」。实测 tid=48003173 第 1 页那 6 处
 * 「云端已修改」全是这一类差异，不是服务端真改了。
 *
 * 标签内容变化（比如 [b] 加粗、图片地址、引用的楼层号）一律算正文变更，不做模糊匹配。
 */
object ContentNormalizer {

    /** 大小写、斜杠、空格都不敏感的换行标签；`<br>` 与 `<br />` 一并收掉 */
    private val BREAK_TAG = Regex("(?i)<\\s*br\\s*/?\\s*>")

    /**
     * 归一化后的正文；rawContent 为空时返回 null，调用方据此跳过比对。
     *
     * 返回 null 而不是空串，是为了和「正文真的是空」区分开：拿不到原文时不判变更，
     * 避免把服务端字段缺失当成「这一楼被清空了」。
     */
    fun normalize(raw: String?): String? {
        if (raw.isNullOrEmpty()) {
            return null
        }
        val cleaned = raw
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .replace(BREAK_TAG, "\n")
            .replace('\u00A0', ' ')
            .replace("\u2007", " ")
            .replace("\u202F", " ")
            .replace("\u200B", "")
            .replace("\u200C", "")
            .replace("\u200D", "")
            .replace("\uFEFF", "")

        val kept = ArrayList<String>(cleaned.length / 8 + 1)
        var pendingBlankLine = false
        for (line in cleaned.split('\n')) {
            val trimmed = line.trimEnd(' ', '\t')
            if (trimmed.isEmpty()) {
                // 只有前面已经有内容时才保留一个空行，开头的空行直接丢
                if (kept.isNotEmpty()) {
                    pendingBlankLine = true
                }
                continue
            }
            if (pendingBlankLine) {
                kept.add("")
                pendingBlankLine = false
            }
            kept.add(trimmed)
        }
        if (kept.isEmpty()) {
            return null
        }
        val result = kept.joinToString("\n").trimEnd(' ', '\t')
        return if (result.isEmpty()) null else result
    }

    /**
     * 归一化正文的 SHA-256。
     *
     * 只用来判断「等不等」，不参与展示；存库里比存整段归一化正文省空间，
     * 也能让「这一楼有没有被改过」的比较变成一次字符串比较。
     */
    fun hash(raw: String?): String? {
        val normalized = normalize(raw) ?: return null
        val digest = MessageDigest.getInstance("SHA-256")
        val bytes = digest.digest(normalized.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            if (v < 0x10) {
                sb.append('0')
            }
            sb.append(Integer.toHexString(v))
        }
        return sb.toString()
    }
}
