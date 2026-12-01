package gov.anzong.androidnga.ui.ast

import android.graphics.drawable.Drawable
import android.view.ViewGroup
import android.widget.ImageView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.bumptech.glide.Glide
import com.bumptech.glide.request.target.CustomTarget
import com.bumptech.glide.request.transition.Transition
import com.client.androidnga.core.ast.MediaKind
import com.client.androidnga.core.ast.NgaDocument
import com.client.androidnga.core.ast.NgaNode
import com.client.androidnga.core.image.NgaImageHost
import com.justwen.androidnga.ui.compose.widget.GlideAsyncImage
import gov.anzong.androidnga.Utils
import gov.anzong.androidnga.db.cache.PerfTrace
import gov.anzong.androidnga.core.decode.ForumEmoticonDecoder
import sp.phone.util.NgaLinkRouter
import kotlin.math.roundToInt

/**
 * 原生正文渲染器：只处理 [NgaDocument] 的语义节点，不解释 HTML/CSS。
 *
 * 布局目标是与 WebView 侧 `style.css` 对齐，所以这里刻意不引入「更好看」的间距与配色，
 * 而是照抄浏览器会算出来的结果：块与块之间不加 margin，行间距由 `\n` 和字体度量决定。
 *
 * 表格只支持 `colspan` 与 `width`；`rowspan` 由 [NgaAstRenderPolicy] 判给 WebView。
 */
@Composable
fun NgaAstContent(
    document: NgaDocument,
    modifier: Modifier = Modifier,
    contentPadding: Dp = 8.dp,
    textStyle: TextStyle = MaterialTheme.typography.bodyMedium,
    baseFontPx: Float = NgaAstStyles.BODY_FONT_PX,
    emoticonSize: Int = 20,
) {
    val config = remember(baseFontPx, emoticonSize) { AstConfig(baseFontPx, emoticonSize) }
    val context = LocalContext.current
    // 链接点击统一接管。LinkAnnotation.Url 不带 listener 时默认把 url 交给系统打开，
    // 结果连 NGA 自己的帖子链接也会跳外部浏览器；这里换成应用内路由，
    // 只有外部链接才回落系统，分流口径与 WebView 侧 WebViewClientEx 保持一致。
    val linkHandler = remember(context) {
        object : UriHandler {
            override fun openUri(uri: String) {
                if (!NgaLinkRouter.open(context, uri)) {
                    NgaLinkRouter.openExternally(context, uri)
                }
            }
        }
    }
    SelectionContainer {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = contentPadding, vertical = 4.dp)
        ) {
            CompositionLocalProvider(
                LocalAstConfig provides config,
                LocalUriHandler provides linkHandler,
            ) {
                RenderNodes(document.nodes, textStyle)
            }
        }
    }
}

/** 行内渲染需要的两个外部参数：百分比字号的基准值、表情图宽度 */
internal data class AstConfig(val baseFontPx: Float, val emoticonSize: Int)

private val LocalAstConfig = compositionLocalOf { AstConfig(NgaAstStyles.BODY_FONT_PX, 20) }

private sealed class Chunk {
    data class Inline(val nodes: List<NgaNode>) : Chunk()
    data class Block(val node: NgaNode) : Chunk()
}

internal class InlineTextResult(
    val text: AnnotatedString,
    val inlineContent: Map<String, InlineTextContent>,
)

data class NgaAstPost(
    val content: NgaDocument,
    val signature: NgaDocument?,
    /** 楼层标题，对应 WebView 模板里的 div.title，只加粗、不放大字号 */
    val subject: String? = null,
    /** 楼中楼，对应 html_comment_template.html 里的评论表 */
    val comments: List<NgaAstComment> = emptyList(),
    /** 附件列表，对应 HtmlAttachmentBuilder 的附件表 */
    val attachments: List<NgaAstAttachment> = emptyList(),
    /** 投票结果，对应 HtmlVoteBuilder 拼出的那段 */
    val vote: NgaAstVote? = null,
)

/** 楼中楼的一条：头像 + 加粗作者(时间) + 正文 */
data class NgaAstComment(
    val author: String?,
    val avatarUrl: String?,
    val postTime: String?,
    val content: NgaDocument?,
)

/** 附件：图片给缩略图，音视频给文件名 */
data class NgaAstAttachment(
    val label: String,
    val url: String,
    val thumbUrl: String?,
    /** 图片附件在帖内直接画缩略图（WebView 里是「点击显示附件」按钮，点了也是内联出图） */
    val isImage: Boolean = false,
)

/** 投票结果，[lines] 已经是最终要显示的文字行 */
data class NgaAstVote(val lines: List<String>)

private val BLOCK_TAGS = setOf(
    "quote", "collapse", "table", "list", "code", "align", "img",
    "flash", "video", "audio", "hr"
)

@Composable
internal fun RenderNodes(nodes: List<NgaNode>, textStyle: TextStyle) {
    val chunks = remember(nodes) { buildChunks(nodes) }
    // div style='text-align:xxx' 影响的是行内文字对齐，不是块的位置，
    // 所以往下传的是 TextStyle.textAlign，而不是 Column 的 horizontalAlignment。
    val align = LocalTextAlign.current
    val effective = if (align != null) textStyle.copy(textAlign = align) else textStyle
    Column {
        chunks.forEach { chunk ->
            when (chunk) {
                is Chunk.Inline -> {
                    val inline = buildInlineText(chunk.nodes)
                    if (inline.text.isNotEmpty()) {
                        Text(
                            text = inline.text,
                            inlineContent = inline.inlineContent,
                            style = effective,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                is Chunk.Block -> RenderBlock(chunk.node, effective)
            }
        }
    }
}

private fun buildChunks(nodes: List<NgaNode>): List<Chunk> {
    val result = mutableListOf<Chunk>()
    val inline = mutableListOf<NgaNode>()
    var afterBlock = false

    fun flush(trimTrailingBreak: Boolean) {
        if (trimTrailingBreak) {
            while (inline.isNotEmpty() && inline.last() is NgaNode.Break) {
                inline.removeAt(inline.lastIndex)
            }
        }
        if (inline.isNotEmpty()) {
            result.add(Chunk.Inline(inline.toList()))
            inline.clear()
        }
    }

    nodes.forEach { node ->
        if (isBlockNode(node)) {
            // 块级元素本身就从新的一行开始，前后那一个换行不该再各贡献一个空行
            flush(trimTrailingBreak = true)
            result.add(Chunk.Block(node))
            afterBlock = true
        } else if (afterBlock && node is NgaNode.Break) {
            afterBlock = false
        } else {
            afterBlock = false
            inline.add(node)
        }
    }
    flush(trimTrailingBreak = false)
    return result
}

/** 去掉列表项、表格单元格这类容器首尾多余的空行 */
internal fun trimEdgeBreaks(nodes: List<NgaNode>): List<NgaNode> {
    var start = 0
    var end = nodes.size
    while (start < end && nodes[start] is NgaNode.Break) start++
    while (end > start && nodes[end - 1] is NgaNode.Break) end--
    return if (start == 0 && end == nodes.size) nodes else nodes.subList(start, end)
}

internal fun isBlockNode(node: NgaNode): Boolean {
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
            "code" -> CodeBlock(node, textStyle)
            "align" -> AlignBlock(node, textStyle)
            else -> RenderInlineOnly(node, textStyle)
        }
        else -> RenderInlineOnly(node, textStyle)
    }
}

@Composable
private fun RenderInlineOnly(node: NgaNode, textStyle: TextStyle) {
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

/**
 * `div.quote`：1px #888 边框 + 10px 内边距，背景色在 light / dark 两份 css 里分别给值。
 * 没有外边距，也不要左侧竖条——WebView 里没有这个。
 */
@Composable
private fun QuoteBlock(node: NgaNode.Tagged, textStyle: TextStyle) {
    val dark = NgaAstStyles.isDark()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(NgaAstStyles.quoteBackground(dark))
            .border(NgaAstStyles.HAIRLINE, NgaAstStyles.QUOTE_BORDER)
            .padding(10.dp)
    ) {
        RenderNodes(node.children, textStyle)
    }
}

/**
 * `[code]` 在 WebView 里复用的是同一套 quote 样式，前面加一个 `Code:` 前缀，
 * 并没有等宽字体。这里照抄，不额外美化。
 */
@Composable
private fun CodeBlock(node: NgaNode.Tagged, textStyle: TextStyle) {
    val dark = NgaAstStyles.isDark()
    // `Code:` 和内容首行是连排的，不是独立一行
    val inline = buildInlineText(trimEdgeBreaks(node.children))
    val body = buildAnnotatedString {
        append("Code:")
        append(inline.text)
    }
    Text(
        text = body,
        inlineContent = inline.inlineContent,
        style = textStyle,
        modifier = Modifier
            .fillMaxWidth()
            .background(NgaAstStyles.quoteBackground(dark))
            .border(NgaAstStyles.HAIRLINE, NgaAstStyles.QUOTE_BORDER)
            .padding(10.dp)
    )
}

/**
 * `[collapse]` 在 WebView 里是「原生 button + 一个默认隐藏的 div.collapse」，
 * 展开后 div 才出现，并带 margin-top 5px。
 */
@Composable
private fun CollapseBlock(node: NgaNode.Tagged, textStyle: TextStyle) {
    var expanded by remember(node) { mutableStateOf(false) }
    val title = node.attributes["title"]?.takeIf { it.isNotBlank() }
    val dark = NgaAstStyles.isDark()
    val buttonText = if (expanded) {
        if (title != null) "点击隐藏内容 : $title" else "点击隐藏内容"
    } else {
        if (title != null) "点击显示内容 : $title" else "点击显示内容"
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = buttonText,
            // 浏览器 button 默认 13px，这里按 13/24 跟着正文一起缩放
            fontSize = textStyle.fontSize * (NgaAstStyles.BUTTON_FONT_PX / NgaAstStyles.BODY_FONT_PX),
            color = LocalContentColor.current,
            modifier = Modifier
                .background(
                    NgaAstStyles.buttonBackground(dark),
                    RoundedCornerShape(3.dp)
                )
                .border(1.dp, NgaAstStyles.BUTTON_BORDER, RoundedCornerShape(3.dp))
                .clickable { expanded = !expanded }
                .padding(horizontal = 6.dp, vertical = 3.dp)
        )
        if (expanded) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = NgaAstStyles.COLLAPSE_MARGIN_TOP)
                    .border(NgaAstStyles.HAIRLINE, NgaAstStyles.COLLAPSE_BORDER)
                    .padding(NgaAstStyles.COLLAPSE_PADDING)
            ) {
                RenderNodes(trimEdgeBreaks(node.children), textStyle)
            }
        }
    }
}

/**
 * `ul > li`：浏览器默认给 40px 的 padding-inline-start，圆点在内容左侧。
 * `[list=1]` 之类没有在 WebView 里做有序处理（`ForumBasicDecoder` 统一转 `<ul>`），所以这里也只画圆点。
 */
@Composable
private fun ListBlock(node: NgaNode.Tagged, textStyle: TextStyle) {
    val items = node.children.filterIsInstance<NgaNode.Tagged>().filter { it.tag == "*" }
    Column {
        if (items.isEmpty()) {
            RenderNodes(node.children, textStyle)
        } else {
            items.forEach { item ->
                Row(modifier = Modifier.fillMaxWidth()) {
                    Box(
                        modifier = Modifier.width(NgaAstStyles.LIST_INDENT),
                        contentAlignment = Alignment.CenterEnd
                    ) {
                        Text(text = "•", style = textStyle)
                    }
                    Box(modifier = Modifier.weight(1f)) {
                        // `[*]xxx\n` 末尾那个换行只是分隔符，不该在项内再撑出一行
                        RenderNodes(trimEdgeBreaks(item.children), textStyle)
                    }
                }
            }
        }
    }
}

@Composable
private fun AlignBlock(node: NgaNode.Tagged, textStyle: TextStyle) {
    val alignment = when (node.attributes["align"]?.lowercase()) {
        "center" -> Alignment.CenterHorizontally
        "right" -> Alignment.End
        else -> Alignment.Start
    }
    val textAlign = when (node.attributes["align"]?.lowercase()) {
        "center" -> TextAlign.Center
        "right" -> TextAlign.End
        else -> TextAlign.Start
    }
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = alignment
    ) {
        CompositionLocalProvider(LocalTextAlign provides textAlign) {
            RenderNodes(node.children, textStyle)
        }
    }
}

private val LocalTextAlign = compositionLocalOf<TextAlign?> { null }

/**
 * `img { max-width: 100% }`：按原始比例显示，小图不放大，大图缩到父宽。
 *
 * 用 `adjustViewBounds` 让 ImageView 自己按 bitmap 比例算高度；
 * `maxWidth` 取父容器的实际像素宽，这样宽图会缩小、窄图保持原尺寸。
 */
@Composable
private fun AstImage(node: NgaNode.Image) {
    val url = resolveImageUrl(node.url)
    val context = LocalContext.current
    // 和 WebView 里点图一致：进 App 内的 ImageZoomActivity 看大图
    Box(modifier = Modifier.clickable { openInAppGallery(context, arrayOf(url), url) }) {
        AstRemoteImage(url = url)
    }
}

/**
 * 远程图片按原始比例内联显示，宽度不超过可用宽度。
 *
 * 正文图片和附件缩略图共用这一套：先 Glide 取回 intrinsic 尺寸再交给 Compose 算宽高，
 * 不要丢给 ImageView 自己 adjustViewBounds，那样在 AndroidView 里会多出空白。
 */
@Composable
internal fun AstRemoteImage(url: String) {
    val context = LocalContext.current
    var intrinsic by remember(url) { mutableStateOf<Pair<Int, Int>?>(null) }

    DisposableEffect(url) {
        val target = object : CustomTarget<Drawable>() {
            override fun onResourceReady(resource: Drawable, transition: Transition<in Drawable>?) {
                val w = resource.intrinsicWidth
                val h = resource.intrinsicHeight
                if (w > 0 && h > 0) intrinsic = w to h
            }

            // 图片取不回来时这里什么都不做，整块直接不渲染，屏幕上只剩附件外框。
            // 「附件/正文图空白」这类问题只能靠这条日志区分「URL 错了」和「加载失败」。
            override fun onLoadFailed(errorDrawable: Drawable?) {
                PerfTrace.mark("img.fail", 0, 0, url.take(120))
            }

            override fun onLoadCleared(placeholder: Drawable?) = Unit
        }
        Glide.with(context).asDrawable().load(url).into(target)
        onDispose { Glide.with(context.applicationContext).clear(target) }
    }

    val size = intrinsic ?: return
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val density = LocalDensity.current
        val maxWidthDp = with(density) { constraints.maxWidth.toDp() }
        val naturalWidthDp = with(density) { size.first.toDp() }
        val widthDp = if (naturalWidthDp < maxWidthDp) naturalWidthDp else maxWidthDp
        val heightDp = widthDp * (size.second.toFloat() / size.first)
        GlideAsyncImage(
            model = url,
            contentDescription = null,
            modifier = Modifier.width(widthDp).height(heightDp),
            contentScale = ContentScale.Fit,
        )
    }
}

/**
 * `[flash=video]` / `[flash=audio]`：WebView 里是原生 video/audio 标签，
 * 原生侧不内嵌播放器，做成外链卡片，点开交给系统。
 */
@Composable
private fun AstMedia(node: NgaNode.Media) {
    val label = when (node.kind) {
        MediaKind.VIDEO -> "▶ 视频"
        MediaKind.AUDIO -> "♪ 音频"
        MediaKind.LINK -> "打开媒体"
    }
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(text = label, color = NgaAstStyles.LINK_COLOR, style = MaterialTheme.typography.bodyMedium)
        AstLinkText(text = node.url, action = node.url)
    }
}

@Composable
private fun AstLinkText(text: String, action: String) {
    val annotated = buildAnnotatedString {
        withLink(LinkAnnotation.Url(action, TextLinkStyles(SpanStyle(color = NgaAstStyles.LINK_COLOR)))) {
            append(text)
        }
    }
    Text(text = annotated, style = MaterialTheme.typography.bodyMedium)
}

/**
 * 表情图的真实像素尺寸。
 *
 * WebView 侧的表情宽度不是统一写死的：模板 `<body onload="modifyEmotionSize()">` 只会给
 * `class='emoticon'` 的图片设宽度，而这个 class 只出现在 ac / a2 两类的 HTML 模板里
 * （见 ForumEmoticonDecoder 的 HTML_EMOTICON_ACNIANG 与 HTML_EMOTICON）。
 * 换句话说：ac / a2 被拉到「表情尺寸」那个值，ng / pst / dt / pg 保持 PNG 原尺寸。
 * 原生要照抄这个结果，就必须知道原图多大，所以这里按 assets 路径读一次并缓存。
 */
private object StickerMetrics {

    private val cache = HashMap<String, Pair<Int, Int>>()

    fun sizeOf(assetPath: String): Pair<Int, Int> {
        cache[assetPath]?.let { return it }
        val options = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        try {
            gov.anzong.androidnga.base.util.ContextUtils.getContext().assets
                .open(assetPath).use { stream ->
                    android.graphics.BitmapFactory.decodeStream(stream, null, options)
                }
        } catch (e: Throwable) {
            // assets 里没有这张图时按拿不到处理，调用方会退回表情尺寸那个方形
        }
        val result = if (options.outWidth > 0 && options.outHeight > 0) {
            options.outWidth to options.outHeight
        } else {
            0 to 0
        }
        cache[assetPath] = result
        return result
    }
}

@Composable
internal fun buildInlineText(nodes: List<NgaNode>): InlineTextResult {
    val config = LocalAstConfig.current
    val stickerAssets = mutableMapOf<String, String>()
    collectStickerAssets(nodes, stickerAssets)

    // WebView 侧的表情尺寸规则（实测对齐）：
    //   ac / a2 —— script.js 把 width 设成表情尺寸，height 由浏览器按原图比例算；
    //   其它分类 —— 没有 emoticon class，保持 PNG 原宽高。
    // Compose 的内联占位必须给出确定的宽高，所以这里把两种规则都算成具体 dp。
    val emoticonSize = config.emoticonSize.coerceAtLeast(1)
    val inlineContent = stickerAssets.mapValues { (key, assetPath) ->
        val category = key.removePrefix("sticker:").substringBefore(':')
        val forced = category == "ac" || category == "a2"
        val (rawWidth, rawHeight) = StickerMetrics.sizeOf(assetPath)
        val widthDp: Int
        val heightDp: Int
        if (forced) {
            widthDp = emoticonSize
            heightDp = if (rawWidth > 0 && rawHeight > 0) {
                (emoticonSize * rawHeight.toFloat() / rawWidth).roundToInt().coerceAtLeast(1)
            } else {
                emoticonSize
            }
        } else if (rawWidth > 0 && rawHeight > 0) {
            widthDp = rawWidth
            heightDp = rawHeight
        } else {
            widthDp = emoticonSize
            heightDp = emoticonSize
        }
        InlineTextContent(
            Placeholder(
                width = widthDp.sp,
                height = heightDp.sp,
                placeholderVerticalAlign = PlaceholderVerticalAlign.Center
            )
        ) {
            GlideAsyncImage(
                model = "file:///android_asset/$assetPath",
                contentDescription = key,
                modifier = Modifier.size(widthDp.dp, heightDp.dp),
                contentScale = ContentScale.Fit
            )
        }
    }

    val text = buildAnnotatedString {
        appendInline(nodes, SpanStyle(), stickerAssets, config.baseFontPx)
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
    // 只存 assets 相对路径，file:// 前缀由渲染处拼，StickerMetrics 读尺寸也用这个相对路径
    return "$category/$asset"
}

private fun AnnotatedString.Builder.appendInline(
    nodes: List<NgaNode>,
    style: SpanStyle,
    stickerAssets: Map<String, String>,
    baseFontPx: Float,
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
            is NgaNode.Mention -> withStyle(
                style.copy(color = NgaAstStyles.LINK_COLOR, fontWeight = FontWeight.Bold)
            ) {
                append("@${node.name}")
            }
            is NgaNode.Image -> append("[图片]")
            is NgaNode.Media -> append("[媒体]")
            is NgaNode.Tagged -> appendTaggedInline(node, style, stickerAssets, baseFontPx)
        }
    }
}

private fun AnnotatedString.Builder.appendTaggedInline(
    node: NgaNode.Tagged,
    style: SpanStyle,
    stickerAssets: Map<String, String>,
    baseFontPx: Float,
) {
    when (node.tag) {
        "b" -> withStyle(style.copy(fontWeight = FontWeight.Bold)) {
            appendInline(node.children, style.copy(fontWeight = FontWeight.Bold), stickerAssets, baseFontPx)
        }
        "i" -> withStyle(style.copy(fontStyle = FontStyle.Italic)) {
            appendInline(node.children, style.copy(fontStyle = FontStyle.Italic), stickerAssets, baseFontPx)
        }
        "u" -> withStyle(style.copy(textDecoration = TextDecoration.Underline)) {
            appendInline(node.children, style.copy(textDecoration = TextDecoration.Underline), stickerAssets, baseFontPx)
        }
        "del" -> withStyle(style.copy(textDecoration = TextDecoration.LineThrough)) {
            appendInline(node.children, style.copy(textDecoration = TextDecoration.LineThrough), stickerAssets, baseFontPx)
        }
        "color" -> {
            val color = NgaAstCssColors.parse(node.attributes["color"] ?: node.attributes["value"])
            val next = if (color != null) style.copy(color = color) else style
            withStyle(next) { appendInline(node.children, next, stickerAssets, baseFontPx) }
        }
        "size" -> {
            val size = parseFontSize(node.attributes["size"] ?: node.attributes["value"], baseFontPx)
            val next = if (size != null) style.copy(fontSize = size) else style
            withStyle(next) { appendInline(node.children, next, stickerAssets, baseFontPx) }
        }
        "url", "link" -> {
            val href = node.attributes["href"]?.takeIf { it.isNotBlank() } ?: node.childrenText()
            if (href.isNullOrBlank() || !href.startsWith("http")) {
                appendInline(node.children, style, stickerAssets, baseFontPx)
            } else {
                withLink(
                    LinkAnnotation.Url(
                        url = href,
                        styles = TextLinkStyles(
                            style = SpanStyle(color = NgaAstStyles.LINK_COLOR)
                        )
                    )
                ) {
                    appendInline(node.children, style, stickerAssets, baseFontPx)
                }
            }
        }
        "uid", "tid", "pid", "at" -> {
            val next = style.copy(color = NgaAstStyles.LINK_COLOR, fontWeight = FontWeight.Bold)
            withStyle(next) { appendInline(node.children, next, stickerAssets, baseFontPx) }
        }
        "dice" -> withStyle(style.copy(color = NgaAstStyles.LINK_COLOR)) {
            append("[")
            appendInline(node.children, style, stickerAssets, baseFontPx)
            append("]")
        }
        "align" -> appendInline(node.children, style, stickerAssets, baseFontPx)
        else -> appendInline(node.children, style, stickerAssets, baseFontPx)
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

/**
 * `[size=n]` / `[size=n%]` 在 `ForumBasicDecoder` 里被转成 `font-size:n%`，
 * 百分比相对 `body { font-size: 24px }`。所以这里必须按百分比算，
 * 不能像以前那样拿 n 当像素值（`[size=150]` 会被算成 150sp）。
 *
 * 顺带说明一个已知差异：同一个 span 上 WebView 还设了 `line-height:n%`，
 * 而 Compose 的行内 `SpanStyle` 改不了行高，这部分对不上，但只影响大字号段落。
 */
private fun parseFontSize(raw: String?, baseFontPx: Float): TextUnit? {
    val value = raw?.trim()?.removePrefix("=")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val percent = value.removeSuffix("%").toFloatOrNull() ?: return null
    if (percent <= 0f) return null
    return (baseFontPx * percent / 100f).sp
}

/**
 * 正文图片地址补全。
 *
 * NGA 服务端给的正文图有两种写法：绝对地址，和相对附件路径
 * （`./mon_202611/28/xxx.jpg`、`mon_...`、`attachments/mon_...`）。
 * 相对路径必须落到附件图床 [NgaImageHost.ATTACH_HOST] 的 `/attachments/` 下，
 * 拼到主站域名上是 404（`https://bbs.nga.cn/mon_...` 取不到任何东西），
 * 表现为整楼正文图片空白。WebView 通道一直按 `http://<图床>/attachments` 拼，这里对齐。
 *
 * 用 `http://` 是有意的：NGA 图床只有 http 稳定，明文白名单里已放行这些主机。
 */
internal fun resolveImageUrl(raw: String): String {
    val url = raw.trim()
    val attachPath = url.removePrefix("./").removePrefix("/")
    if (attachPath.startsWith("mon_") || attachPath.startsWith("attachments/")) {
        val rest = attachPath.removePrefix("attachments/")
        return "http://${NgaImageHost.ATTACH_HOST}/attachments/$rest"
    }
    return when {
        url.startsWith("http://") || url.startsWith("https://") || url.startsWith("data:") ||
            url.startsWith("file://") || url.startsWith("content://") -> url
        url.startsWith("//") -> "https:$url"
        url.startsWith("./") -> Utils.getNGAHost() + url.removePrefix("./")
        url.startsWith("/") -> Utils.getNGAHost().removeSuffix("/") + url
        else -> Utils.getNGAHost() + url
    }
}
