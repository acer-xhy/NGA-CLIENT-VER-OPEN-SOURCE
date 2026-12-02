package gov.anzong.androidnga.ui.ast

import com.client.androidnga.core.ast.NgaAstParser
import com.client.androidnga.core.ast.NgaDocument
import com.client.androidnga.core.ast.NgaNode
import com.client.androidnga.core.data.html.AttachmentData
import com.client.androidnga.core.data.model.ThreadPostInfo
import com.client.androidnga.core.image.NgaImageHost
import kotlin.math.roundToInt

/**
 * 判断一个楼层能不能走原生渲染。
 *
 * 分流原则是「按布局能力」而不是「按字段有无」：
 * 只要 Compose 这边能摆出版式，就走原生；只有布局能力够不上的才回退 WebView。
 *
 * 回退（C 级，布局能力不足）：
 * - `[l]` / `[r]` 浮动图文绕排 —— Compose 的 Text 不支持文字环绕
 * - `[font]` 字体族 —— 系统字体缺字就还原不了
 * - `[style]` 任意 CSS —— 等于要一个 CSS 引擎
 * - 表格 `rowspan` / 嵌套表格 —— 没有跨行原语
 * - `[album]` / `[bilibili]` / `[crypt]` / `[randomblock]` 等未实现标签
 *
 * 不再回退（A/B 级已经实现）：
 * - `subject`：作为标题块渲染，对应模板里的 `div.title`
 * - `alterInfo`：NGA 的楼层操作状态码（`[L6 ...]` / `[A0 ...]`），正常楼层不渲染
 * - `comments`：楼中楼，按 `html_comment_template.html` 的版式渲染
 * - `attachInfo`：附件，按 `HtmlAttachmentBuilder` 的版式渲染
 * - `vote`：投票结果，按 `HtmlVoteBuilder` 的文字口径渲染
 */
object NgaAstRenderPolicy {

    /** 这些标签能原生渲染；不在表里的一律回退 */
    private val SUPPORTED_TAGS = setOf(
        "b", "i", "u", "del", "color", "size", "url", "link",
        "uid", "tid", "pid", "at", "dice", "align", "item", "h", "hip", "comment",
        "quote", "collapse", "table", "tr", "td", "th",
        "list", "*", "code", "img", "flash", "video", "audio", "hr"
    )

    @JvmStatic
    fun canUseAst(row: ThreadPostInfo): Boolean = parsePostIfSupported(row) != null

    @JvmStatic
    fun parsePostIfSupported(row: ThreadPostInfo): NgaAstPost? {
        val raw = row.rawContent ?: return null
        if (raw.isBlank()) return null
        if (row.formatHtml.isNullOrBlank()) return null
        // 楼中楼展开后的独立楼层仍然走 WebView，避免和楼中楼块重复
        if (row.isComment) return null

        val content = NgaAstParser.parse(raw)
        if (!supports(content)) return null

        val signature = row.signature
            ?.takeIf { it.isNotBlank() }
            ?.let { NgaAstParser.parse(it) }
        if (signature != null && !supports(signature)) return null

        val comments = row.comments.map { comment ->
            val body = comment.rawContent
                ?.let { stripCommentAuthor(it) }
                ?.takeIf { it.isNotBlank() }
                ?.let { NgaAstParser.parse(it) }
            if (body != null && !supports(body)) return null
            NgaAstComment(
                author = comment.author,
                avatarUrl = comment.avatarUrl,
                postTime = comment.postDate,
                content = body,
            )
        }

        return NgaAstPost(
            content = content,
            signature = signature,
            tid = row.tid,
            subject = row.subject?.takeIf { it.isNotBlank() },
            comments = comments,
            attachments = buildAttachments(row.attachInfo),
            vote = buildVote(row.vote),
            hotReplies = buildHotReplies(row),
            pid = row.pid,
            // 直接传引用，不是拷贝：图片加载完成后渲染层往这张表里写，
            // 等于同时写回了内存楼层对象，下次落库 / 再进帖子都能直接用上。
            imageSizes = row.imageSizes,
        )
    }

    /**
     * 热点回复（只有 0 楼有）。
     *
     * 它是网页版正文后的一个附加区块，不参与「整楼能不能原生渲染」的判定：
     * 某一条解析不了（含未支持的标签）就丢掉这一条，其余照画，整楼不回退 WebView。
     */
    private fun buildHotReplies(row: ThreadPostInfo): List<NgaAstHotReply> {
        if (row.hotReplies.isEmpty()) return emptyList()
        return row.hotReplies.mapNotNull { reply ->
            val body = reply.rawContent
                ?.takeIf { it.isNotBlank() }
                ?.let { NgaAstParser.parse(it) }
                ?: return@mapNotNull null
            if (!supports(body)) return@mapNotNull null
            NgaAstHotReply(
                tid = reply.tid.takeIf { it > 0 } ?: row.tid,
                pid = reply.pid,
                lou = reply.lou,
                author = reply.author,
                avatarUrl = reply.avatarUrl,
                postTime = reply.postDate,
                content = body,
            )
        }
    }

    @JvmStatic
    fun parseIfSupported(row: ThreadPostInfo): NgaDocument? = parsePostIfSupported(row)?.content

    @JvmStatic
    fun supports(document: NgaDocument): Boolean = document.nodes.all { supportsNode(it) }

    private fun supportsNode(node: NgaNode): Boolean = when (node) {
        is NgaNode.Text, is NgaNode.Break, is NgaNode.Sticker, is NgaNode.Mention,
        is NgaNode.Image, is NgaNode.Media -> true

        is NgaNode.Tagged -> {
            when {
                node.tag !in SUPPORTED_TAGS -> false
                // 跨行单元格没有对应布局原语
                (node.tag == "td" || node.tag == "th") &&
                    (node.attributes["rowspan"]?.toIntOrNull() ?: 1) > 1 -> false
                // 表格套表格
                node.tag == "table" && containsTag(node.children, "table") -> false
                else -> node.children.all { supportsNode(it) }
            }
        }
    }

    private fun containsTag(nodes: List<NgaNode>, tag: String): Boolean =
        nodes.any {
            it is NgaNode.Tagged && (it.tag == tag || containsTag(it.children, tag))
        }

    /**
     * 评论的 rawContent 形如 `[b]作者[/b]时间\n正文`，
     * `HtmlCommentBuilder` 会把第一个 `[/b]` 之前的部分切掉，这里保持同一口径。
     */
    private fun stripCommentAuthor(raw: String): String {
        val end = raw.indexOf("[/b]")
        return if (end >= 0) raw.substring(end + 4) else raw
    }

    /**
     * 附件域名兜底。
     *
     * 取值必须跟网页版一致：网页 `<head>` 里是 `__ATTACH_BASE_VIEW = 'img.nga.cn'`。
     * 早先这里（以及 ForumImageDecoder）用的是 `img.nga.178.com`，那个域名在移动网络下
     * 经常解析不出来，表现为图片白框、点开报 DNS 错误。
     */
    private val defaultAttachHost = NgaImageHost.ATTACH_HOST

    private fun buildAttachments(list: List<AttachmentData>): List<NgaAstAttachment> {
        if (list.isEmpty()) return emptyList()
        return list.map { attachment ->
            val relative = attachment.attachUrl.orEmpty()
            val host = attachment.attachmentHost
                ?.trim()
                ?.takeIf { it.isNotBlank() && it != "null" }
                ?.trimEnd('/')
                ?: defaultAttachHost
            val url = when {
                relative.startsWith("http://", true) || relative.startsWith("https://", true) -> relative
                else -> "http://$host/attachments/$relative"
            }
            val thumbUrl = if (url.startsWith("http", true) && attachment.thumb == "1") "$url.thumb.jpg" else url
            val name = relative.substringAfterLast('/').ifBlank { relative }
            val isImage = !relative.contains("mp3") && !relative.contains("mp4")
            val label = when {
                relative.contains("mp3") -> "♪ 音频：$name"
                relative.contains("mp4") -> "▶ 视频：$name"
                else -> "图片附件：$name"
            }
            NgaAstAttachment(label = label, url = url, thumbUrl = thumbUrl, isImage = isImage)
        }
    }

    /**
     * 与 `HtmlVoteBuilder.build` 保持一致：
     * `vote` 是 `key~value` 交替拼接的串，type 0/1 是选项票数，2 是评分，3 是总分。
     * 解析失败时给和 WebView 一样的兜底文案。
     */
    private fun buildVote(raw: String?): NgaAstVote? {
        if (raw.isNullOrBlank()) return null
        return runCatching {
            val parts = raw.split("~")
            val map = HashMap<String, String>()
            var index = 0
            while (index + 1 < parts.size) {
                map[parts[index]] = parts[index + 1]
                index += 2
            }
            val type = map["type"]
            val lines = mutableListOf<String>()
            when (type) {
                null, "1" -> {
                    lines.add("本楼有投票/投注内容，在菜单中点击投票/投注按钮")
                    map.entries
                        .filter { it.key.toIntOrNull() != null }
                        .forEach { entry ->
                            val count = map["_${entry.key}"]?.split(",")?.firstOrNull().orEmpty()
                            lines.add("${entry.value}　${count}人")
                        }
                }
                "2" -> {
                    map.entries
                        .filter { it.key.toIntOrNull() != null }
                        .forEach { entry ->
                            val score = voteScore(map, entry.key)
                            lines.add("总分：${score.first}分")
                            lines.add("共计${score.second}人评分")
                        }
                }
                "3" -> {
                    map.entries
                        .filter { it.key.toIntOrNull() != null }
                        .forEach { entry -> lines.add("总分：${entry.value}") }
                }
                else -> Unit
            }
            if (lines.isEmpty()) null else NgaAstVote(lines)
        }.getOrElse {
            NgaAstVote(listOf("本楼有投票/投注内容,长按本楼在菜单中点击投票/投注按钮"))
        }
    }

    /** 对应 `HtmlVoteBuilder.getVoteScore`，返回 (分数, 人数) */
    private fun voteScore(map: Map<String, String>, id: String): Pair<String, String> {
        val values = map["_$id"]?.split(",") ?: return "0" to "0"
        val max = map["max"]?.toFloatOrNull() ?: 1f
        val count = values.getOrNull(0)?.toFloatOrNull() ?: 0f
        val sum = values.getOrNull(1)?.toFloatOrNull() ?: 0f
        val total = count * max
        val score = if (total == 0f) 0f else (sum * 1000 / total).roundToInt() / 100f
        return score.toString() to count.toInt().toString()
    }
}
