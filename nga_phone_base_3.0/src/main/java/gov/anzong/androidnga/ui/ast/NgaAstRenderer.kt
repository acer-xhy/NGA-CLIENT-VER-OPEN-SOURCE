package gov.anzong.androidnga.ui.ast

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.client.androidnga.core.ast.MediaKind
import com.client.androidnga.core.ast.NgaDocument
import com.client.androidnga.core.ast.NgaNode
import com.justwen.androidnga.ui.compose.widget.GlideAsyncImage
import gov.anzong.androidnga.Utils
import gov.anzong.androidnga.core.decode.ForumEmoticonDecoder

/**
 * 原生正文渲染器：只处理 [NgaDocument] 的语义节点，不解释 HTML/CSS。
 *
 * 表格是近似渲染：`colspan` 用 weight 合并，`rowspan` 不跨行；
 * 样式标签只映射颜色、字号、粗斜体、下划线/删除线和对齐。
 */
@Composable
fun NgaAstContent(
    document: NgaDocument,
    modifier: Modifier = Modifier,
    contentPadding: Dp = 8.dp,
    textStyle: TextStyle = MaterialTheme.typography.bodyMedium,
) {
    SelectionContainer {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = contentPadding, vertical = 4.dp)
        ) {
            RenderNodes(document.nodes, textStyle)
        }
    }
}

private sealed class Chunk {
    data class Inline(val nodes: List<NgaNode>) : Chunk()
    data class Block(val node: NgaNode) : Chunk()
}

private class InlineTextResult(
    val text: AnnotatedString,
    val inlineContent: Map<String, InlineTextContent>,
)

data class NgaAstPost(
    val content: NgaDocument,
    val signature: NgaDocument?,
)

private val BLOCK_TAGS = setOf(
    "quote", "collapse", "table", "list", "code", "align", "img",
    "flash", "video", "audio", "hr"
)

private val SUPPORTED_TAGS = setOf(
    "b", "i", "u", "del", "color", "size", "url", "link",
    "uid", "tid", "pid", "at", "dice", "align",
    "quote", "collapse", "table", "tr", "td", "th",
    "list", "*", "code", "img", "flash", "video", "audio", "hr"
)

@Composable
private fun RenderNodes(nodes: List<NgaNode>, textStyle: TextStyle) {
    val chunks = remember(nodes) { buildChunks(nodes) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        chunks.forEach { chunk ->
            when (chunk) {
                is Chunk.Inline -> {
                    val inline = buildInlineText(chunk.nodes)
                    if (inline.text.isNotEmpty()) {
                        InlineLines(inline, textStyle)
                    }
                }
                is Chunk.Block -> RenderBlock(chunk.node, textStyle)
            }
        }
    }
}

@Composable
private fun InlineLines(inline: InlineTextResult, textStyle: TextStyle) {
    val lines = remember(inline.text) { splitAnnotatedLines(inline.text) }
    Column {
        lines.forEach { line ->
            if (line.text.isEmpty()) {
                Spacer(Modifier.height(18.dp))
            } else if (inline.inlineContent.isEmpty()) {
                Box(Modifier.fillMaxWidth()) {
                    Text(
                        text = line,
                        style = textStyle,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            } else {
                Box(Modifier.fillMaxWidth()) {
                    Text(
                        text = line,
                        inlineContent = inline.inlineContent,
                        style = textStyle,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

/**
 * 把 AnnotatedString 按换行拆成单行。
 *
 * 不在一个 Text 里塞多行：部分 Compose 版本在 AbstractComposeView + SelectionContainer
 * 组合下会出现多行文本测量/排版异常（表现为换行被摊成竖列）。拆成单行 Text 后，
 * 每一行都走已验证的正常路径，同时保留 span 和 inlineContent。
 */
private fun splitAnnotatedLines(text: AnnotatedString): List<AnnotatedString> {
    val raw = text.text
    if (!raw.contains('\n')) return listOf(text)

    val result = mutableListOf<AnnotatedString>()
    var start = 0
    raw.indices.forEach { index ->
        if (raw[index] == '\n') {
            result.add(text.subSequence(start, index))
            start = index + 1
        }
    }
    if (start < raw.length) {
        result.add(text.subSequence(start, raw.length))
    } else if (result.isEmpty()) {
        result.add(AnnotatedString(""))
    }
    return result
}

private fun buildChunks(nodes: List<NgaNode>): List<Chunk> {
    val result = mutableListOf<Chunk>()
    val inline = mutableListOf<NgaNode>()

    fun flushInline() {
        if (inline.isNotEmpty()) {
            result.add(Chunk.Inline(inline.toList()))
            inline.clear()
        }
    }

    nodes.forEach { node ->
        if (isBlockNode(node)) {
            flushInline()
            result.add(Chunk.Block(node))
        } else {
            inline.add(node)
        }
    }
    flushInline()
    return result
}

private fun isBlockNode(node: NgaNode): Boolean {
    return when (node) {
        is NgaNode.Image, is NgaNode.Media -> true
        is NgaNode.Tagged -> node.tag in BLOCK_TAGS
        else -> false
    }
}

@Composable
private fun RenderBlock(node: NgaNode, textStyle: TextStyle) {
    when (node) {
        is NgaNode.Image -> AstImage(node)
        is NgaNode.Media -> AstMedia(node)
        is NgaNode.Tagged -> when (node.tag) {
            "quote" -> QuoteBlock(node, textStyle)
            "collapse" -> CollapseBlock(node, textStyle)
            "table" -> TableBlock(node, textStyle)
            "list" -> ListBlock(node, textStyle)
            "code" -> CodeBlock(node)
            "align" -> AlignBlock(node, textStyle)
            else -> {
                // img/flash/video/audio 等没有升级成专门节点时，至少把内容显示出来。
                val inline = buildInlineText(listOf(node))
                if (inline.text.isNotEmpty()) {
                    Text(
                        text = inline.text,
                        inlineContent = inline.inlineContent,
                        style = textStyle,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
        else -> {
            val inline = buildInlineText(listOf(node))
            if (inline.text.isNotEmpty()) {
                Text(
                    text = inline.text,
                    inlineContent = inline.inlineContent,
                    style = textStyle,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
private fun QuoteBlock(node: NgaNode.Tagged, textStyle: TextStyle) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
            .padding(vertical = 6.dp, horizontal = 8.dp)
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .fillMaxHeight()
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.55f))
        )
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            RenderNodes(node.children, textStyle)
        }
    }
}

@Composable
private fun CollapseBlock(node: NgaNode.Tagged, textStyle: TextStyle) {
    var expanded by remember(node) { mutableStateOf(false) }
    val title = node.attributes["title"]?.takeIf { it.isNotBlank() } ?: "点击展开"
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
            .clickable { expanded = !expanded }
            .padding(8.dp)
    ) {
        Text(
            text = (if (expanded) "▼ " else "▶ ") + title,
            color = MaterialTheme.colorScheme.primary,
            style = MaterialTheme.typography.bodyMedium
        )
        if (expanded) {
            Spacer(Modifier.height(4.dp))
            RenderNodes(node.children, textStyle)
        }
    }
}

@Composable
private fun TableBlock(node: NgaNode.Tagged, textStyle: TextStyle) {
    val rows = node.children.filterIsInstance<NgaNode.Tagged>().filter { it.tag == "tr" }
    val loose = node.children.filterNot { it is NgaNode.Tagged && it.tag == "tr" }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        if (rows.isEmpty()) {
            RenderNodes(loose, textStyle)
        } else {
            rows.forEach { row ->
                val cells = row.children.filterIsInstance<NgaNode.Tagged>()
                    .filter { it.tag == "td" || it.tag == "th" }
                Row(modifier = Modifier.fillMaxWidth()) {
                    if (cells.isEmpty()) {
                        Box(modifier = Modifier.padding(6.dp)) { RenderNodes(row.children, textStyle) }
                    } else {
                        cells.forEach { cell ->
                            val span = cell.attributes["colspan"]?.toIntOrNull()?.coerceIn(1, 8) ?: 1
                            Box(
                                modifier = Modifier
                                    .weight(span.toFloat())
                                    .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
                                    .padding(6.dp)
                            ) {
                                val inline = buildInlineText(cell.children)
                                val cellStyle = if (cell.tag == "th") {
                                    MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold)
                                } else {
                                    MaterialTheme.typography.bodySmall
                                }
                                Text(
                                    text = inline.text,
                                    inlineContent = inline.inlineContent,
                                    style = cellStyle
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ListBlock(node: NgaNode.Tagged, textStyle: TextStyle) {
    val items = node.children.filterIsInstance<NgaNode.Tagged>().filter { it.tag == "*" }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (items.isEmpty()) {
            RenderNodes(node.children, textStyle)
        } else {
            items.forEachIndexed { index, item ->
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = if (node.attributes["type"] == "1") "${index + 1}." else "•",
                        style = textStyle,
                        modifier = Modifier.width(22.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        RenderNodes(item.children, textStyle)
                    }
                }
            }
        }
    }
}

@Composable
private fun CodeBlock(node: NgaNode.Tagged) {
    val inline = buildInlineText(node.children)
    Text(
        text = inline.text,
        inlineContent = inline.inlineContent,
        fontFamily = FontFamily.Monospace,
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            .padding(8.dp)
    )
}

@Composable
private fun AlignBlock(node: NgaNode.Tagged, textStyle: TextStyle) {
    val alignment = when (node.attributes["align"]?.lowercase()) {
        "center" -> Alignment.CenterHorizontally
        "right" -> Alignment.End
        else -> Alignment.Start
    }
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = alignment
    ) {
        RenderNodes(node.children, textStyle)
    }
}

@Composable
private fun AstImage(node: NgaNode.Image) {
    val url = resolveImageUrl(node.url)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 96.dp, max = 420.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f))
    ) {
        GlideAsyncImage(
            model = url,
            contentDescription = "帖子图片",
            modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp, max = 420.dp),
            contentScale = androidx.compose.ui.layout.ContentScale.Fit
        )
    }
}

@Composable
private fun AstMedia(node: NgaNode.Media) {
    val uriHandler = LocalUriHandler.current
    val label = when (node.kind) {
        MediaKind.VIDEO -> "▶ 视频"
        MediaKind.AUDIO -> "♪ 音频"
        MediaKind.LINK -> "打开媒体"
    }
    Text(
        text = "$label：${node.url}",
        color = MaterialTheme.colorScheme.primary,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { uriHandler.openUri(node.url) }
            .padding(vertical = 4.dp)
    )
}

@Composable
private fun buildInlineText(nodes: List<NgaNode>): InlineTextResult {
    val linkColor = MaterialTheme.colorScheme.primary
    val diceColor = MaterialTheme.colorScheme.tertiary
    val stickerAssets = mutableMapOf<String, String>()
    collectStickerAssets(nodes, stickerAssets)

    val inlineContent = stickerAssets.mapValues { (key, model) ->
        InlineTextContent(
            Placeholder(
                width = 20.sp,
                height = 20.sp,
                placeholderVerticalAlign = PlaceholderVerticalAlign.Center
            )
        ) {
            GlideAsyncImage(
                model = model,
                contentDescription = key,
                modifier = Modifier.size(20.dp),
                contentScale = ContentScale.Fit
            )
        }
    }

    val text = buildAnnotatedString {
        appendInline(nodes, SpanStyle(), linkColor, diceColor, stickerAssets)
    }
    return InlineTextResult(text, inlineContent)
}

private fun collectStickerAssets(nodes: List<NgaNode>, out: MutableMap<String, String>) {
    nodes.forEach { node ->
        when (node) {
            is NgaNode.Sticker -> {
                stickerAsset(node.name)?.let { out[stickerKey(node.name)] = it }
            }
            is NgaNode.Tagged -> collectStickerAssets(node.children, out)
            else -> Unit
        }
    }
}

private fun stickerKey(name: String): String = "sticker:$name"

private fun stickerAsset(name: String): String? {
    val separator = name.indexOf(':')
    if (separator <= 0 || separator >= name.lastIndex) return null
    val category = name.substring(0, separator)
    val emoticon = name.substring(separator + 1)
    val asset = ForumEmoticonDecoder.getEmoticonAsset(category, emoticon) ?: return null
    return "file:///android_asset/$category/$asset"
}

private fun AnnotatedString.Builder.appendInline(
    nodes: List<NgaNode>,
    style: SpanStyle,
    linkColor: Color,
    diceColor: Color,
    stickerAssets: Map<String, String>,
) {
    nodes.forEach { node ->
        when (node) {
            is NgaNode.Text -> append(node.text)
            is NgaNode.Break -> append('\n')
            is NgaNode.Sticker -> {
                val key = stickerKey(node.name)
                if (stickerAssets.containsKey(key)) {
                    appendInlineContent(key, "[${node.name.substringAfter(':')}]")
                } else {
                    append("[${node.name.substringAfter(':')}]")
                }
            }
            is NgaNode.Mention -> withStyle(style.copy(color = linkColor)) {
                append("@${node.name}")
            }
            is NgaNode.Image -> append("[图片]")
            is NgaNode.Media -> append("[媒体]")
            is NgaNode.Tagged -> appendTaggedInline(node, style, linkColor, diceColor, stickerAssets)
        }
    }
}

private fun AnnotatedString.Builder.appendTaggedInline(
    node: NgaNode.Tagged,
    style: SpanStyle,
    linkColor: Color,
    diceColor: Color,
    stickerAssets: Map<String, String>,
) {
    when (node.tag) {
        "b" -> withStyle(style.copy(fontWeight = FontWeight.Bold)) {
            appendInline(node.children, style.copy(fontWeight = FontWeight.Bold), linkColor, diceColor, stickerAssets)
        }
        "i" -> withStyle(style.copy(fontStyle = FontStyle.Italic)) {
            appendInline(node.children, style.copy(fontStyle = FontStyle.Italic), linkColor, diceColor, stickerAssets)
        }
        "u" -> withStyle(style.copy(textDecoration = TextDecoration.Underline)) {
            appendInline(node.children, style.copy(textDecoration = TextDecoration.Underline), linkColor, diceColor, stickerAssets)
        }
        "del" -> withStyle(style.copy(textDecoration = TextDecoration.LineThrough)) {
            appendInline(node.children, style.copy(textDecoration = TextDecoration.LineThrough), linkColor, diceColor, stickerAssets)
        }
        "color" -> {
            val color = parseColor(node.attributes["color"] ?: node.attributes["value"])
            val next = if (color != null) style.copy(color = color) else style
            withStyle(next) { appendInline(node.children, next, linkColor, diceColor, stickerAssets) }
        }
        "size" -> {
            val size = parseFontSize(node.attributes["size"] ?: node.attributes["value"])
            val next = if (size != null) style.copy(fontSize = size) else style
            withStyle(next) { appendInline(node.children, next, linkColor, diceColor, stickerAssets) }
        }
        "url", "link" -> {
            val href = node.attributes["href"]?.takeIf { it.isNotBlank() } ?: node.childrenText()
            if (href.isNullOrBlank() || !href.startsWith("http")) {
                appendInline(node.children, style, linkColor, diceColor, stickerAssets)
            } else {
                withLink(
                    LinkAnnotation.Url(
                        url = href,
                        styles = TextLinkStyles(
                            style = SpanStyle(
                                color = linkColor,
                                textDecoration = TextDecoration.Underline
                            )
                        )
                    )
                ) {
                    appendInline(node.children, style, linkColor, diceColor, stickerAssets)
                }
            }
        }
        "uid", "tid", "pid", "at" -> withStyle(style.copy(color = linkColor)) {
            appendInline(node.children, style.copy(color = linkColor), linkColor, diceColor, stickerAssets)
        }
        "dice" -> withStyle(style.copy(color = diceColor)) {
            append("[")
            appendInline(node.children, style, linkColor, diceColor, stickerAssets)
            append("]")
        }
        "align" -> appendInline(node.children, style, linkColor, diceColor, stickerAssets)
        else -> appendInline(node.children, style, linkColor, diceColor, stickerAssets)
    }
}

private fun NgaNode.Tagged.childrenText(): String {
    val builder = StringBuilder()
    fun walk(nodes: List<NgaNode>) {
        nodes.forEach {
            when (it) {
                is NgaNode.Text -> builder.append(it.text)
                is NgaNode.Break -> builder.append('\n')
                is NgaNode.Tagged -> walk(it.children)
                is NgaNode.Sticker -> builder.append("[s:").append(it.name).append(']')
                is NgaNode.Mention -> builder.append("[@").append(it.name).append(']')
                is NgaNode.Image -> builder.append(it.url)
                is NgaNode.Media -> builder.append(it.url)
            }
        }
    }
    walk(children)
    return builder.toString().trim()
}

private fun parseFontSize(raw: String?): TextUnit? {
    val value = raw?.trim()?.removePrefix("=")?.takeIf { it.isNotEmpty() } ?: return null
    return if (value.endsWith("%")) {
        val percent = value.dropLast(1).toFloatOrNull() ?: return null
        (16f * percent / 100f).sp
    } else {
        val number = value.toFloatOrNull() ?: return null
        if (number <= 7f) (10f + number * 2f).sp else number.sp
    }
}

private fun parseColor(raw: String?): Color? {
    val value = raw?.trim()?.removePrefix("=")?.takeIf { it.isNotEmpty() } ?: return null
    if (value.startsWith("#")) {
        return runCatching { Color(android.graphics.Color.parseColor(value)) }.getOrNull()
    }
    if (value.startsWith("rgb", ignoreCase = true)) {
        return runCatching { Color(android.graphics.Color.parseColor(value)) }.getOrNull()
    }
    return when (value.lowercase()) {
        "red" -> Color(0xFFFF4D4F.toInt())
        "orange" -> Color(0xFFFFA940.toInt())
        "yellow" -> Color(0xFFFFD666.toInt())
        "green" -> Color(0xFF52C41A.toInt())
        "blue" -> Color(0xFF1677FF.toInt())
        "purple" -> Color(0xFF722ED1.toInt())
        "gray", "grey" -> Color(0xFF8C8C8C.toInt())
        "black" -> Color(0xFF000000.toInt())
        "white" -> Color(0xFFFFFFFF.toInt())
        else -> null
    }
}

private fun resolveImageUrl(raw: String): String {
    val url = raw.trim()
    return when {
        url.startsWith("http://") || url.startsWith("https://") || url.startsWith("data:") ||
            url.startsWith("file://") || url.startsWith("content://") -> url
        url.startsWith("//") -> "https:$url"
        url.startsWith("./") -> Utils.getNGAHost() + url.removePrefix("./")
        url.startsWith("/") -> Utils.getNGAHost().removeSuffix("/") + url
        else -> Utils.getNGAHost() + url
    }
}

/**
 * 判断某个楼层能否走原生渲染：结构字段为空、且 AST 不包含暂不支持的标签。
 * 这是阶段 1 的保守开关，后续可以逐项放开。
 */
object NgaAstRenderPolicy {

    @JvmStatic
    fun canUseAst(row: com.client.androidnga.core.data.model.ThreadPostInfo): Boolean =
        parsePostIfSupported(row) != null

    /**
     * 返回正文和签名的 AST；如果正文带评论/附件/投票/编辑信息，
     * 或者正文、签名里有暂不支持的标签，则返回 null，让调用方回退 WebView。
     */
    @JvmStatic
    fun parsePostIfSupported(row: com.client.androidnga.core.data.model.ThreadPostInfo): NgaAstPost? {
        val raw = row.rawContent ?: return null
        if (raw.isBlank()) return null
        if (row.formatHtml.isNullOrBlank()) return null
        if (!row.subject.isNullOrBlank()) return null
        if (!row.alterInfo.isNullOrBlank()) return null
        if (!row.vote.isNullOrBlank()) return null
        if (row.comments.isNotEmpty()) return null
        if (row.attachInfo.isNotEmpty()) return null
        if (row.isComment) return null

        val content = com.client.androidnga.core.ast.NgaAstParser.parse(raw)
        if (!supports(content)) return null

        val signature = row.signature
            ?.takeIf { it.isNotBlank() }
            ?.let { com.client.androidnga.core.ast.NgaAstParser.parse(it) }
        if (signature != null && !supports(signature)) return null

        return NgaAstPost(content, signature)
    }

    /**
     * 只取正文 AST；签名支持情况由 [parsePostIfSupported] 统一判断。
     */
    @JvmStatic
    fun parseIfSupported(row: com.client.androidnga.core.data.model.ThreadPostInfo): NgaDocument? =
        parsePostIfSupported(row)?.content

    @JvmStatic
    fun supports(document: NgaDocument): Boolean = document.nodes.all { supportsNode(it) }

    private fun supportsNode(node: NgaNode): Boolean = when (node) {
        is NgaNode.Text, is NgaNode.Break, is NgaNode.Sticker, is NgaNode.Mention,
        is NgaNode.Image, is NgaNode.Media -> true
        is NgaNode.Tagged -> node.tag in SUPPORTED_TAGS && node.children.all { supportsNode(it) }
    }
}
