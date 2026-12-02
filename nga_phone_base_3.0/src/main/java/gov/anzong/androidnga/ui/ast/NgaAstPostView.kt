package gov.anzong.androidnga.ui.ast

import android.content.Context
import android.graphics.Canvas
import android.util.AttributeSet
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.client.androidnga.core.ast.NgaDocument
import gov.anzong.androidnga.R
import sp.phone.common.PhoneConfiguration
import sp.phone.theme.ThemeManager

/**
 * 单个楼层的原生正文 View。
 *
 * 先用 AbstractComposeView 做阶段 1 的接入验证；后续把整个楼层列表迁到 LazyColumn 时，
 * 可以直接复用 [NgaAstContent]，不再为每个楼层单独创建 ComposeView。
 *
 * 楼层内的顺序与 WebView 侧 `HtmlConvertFactory` + `HtmlBuilder` 一致：
 * 标题 → 正文 → 楼中楼 → 附件 → 热点回复 → 签名 → 投票。
 * 热点回复只有 0 楼有，网页版就挂在正文之后。
 */
class NgaAstPostView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : AbstractComposeView(context, attrs, defStyleAttr) {

    private var currentPost by mutableStateOf<NgaAstPost?>(null)

    @Composable
    override fun Content() {
        val context = LocalContext.current
        val night = ThemeManager.getInstance().isNightMode()
        val accent = Color(ThemeManager.getInstance().getAccentColor(context))
        // darkColorScheme()/lightColorScheme() 每次调用都会新建一整套颜色对象，
        // 而每个楼层都是一个独立的 ComposeView，整页 20 楼就是 20 份。
        // 这里按「夜间模式 + 主题色」缓存，只有主题真的变了才重建。
        val scheme = remember(night, accent) {
            val base = if (night) darkColorScheme() else lightColorScheme()
            base.copy(primary = accent, tertiary = accent)
        }
        val textColor = colorResource(R.color.web_text_color)
        // WebView 侧正文是 CSS 的 24px 再乘上 setTextZoom(默认 70%)，实际只有 16.8px。
        // 原生如果直接拿 24sp，混排时两种楼层字号会差出四成，一眼就能看出割裂。
        // 所以这里跟 WebView 走同一套：正文设置值 × 文字缩放比例。
        val configuration = PhoneConfiguration.getInstance()
        val sizeValue = configuration.topicContentSize * configuration.webViewTextZoom / 100f
        val contentSize = remember(sizeValue) { sizeValue.sp }
        val emoticonSize = configuration.emoticonSize
        // 行高交给字体度量：WebView 的 body 没有设 line-height，走的是 CSS 的 normal，
        // 也就是浏览器按同一套系统字体算出来的行距。原生显式给倍数反而会偏。
        val typography = MaterialTheme.typography
        val contentStyle = remember(contentSize, typography) {
            typography.bodyMedium.copy(
                fontSize = contentSize,
                lineHeight = TextUnit.Unspecified,
            )
        }
        val signatureSize = remember(contentSize) { (contentSize.value - 2f).coerceAtLeast(12f) }
        val signatureStyle = remember(signatureSize, typography) {
            typography.bodySmall.copy(
                fontSize = signatureSize.sp,
                lineHeight = TextUnit.Unspecified,
            )
        }
        val post = currentPost
        // 附件区默认折叠，与 WebView 侧一致：正文里已经内联出图的，不再原样铺一遍。
        // 用 post 当 key——楼层 View 由 RecyclerView 复用，按内容重置才能保证展开状态不串楼；
        // 被回收后再滚回来会重新收起，与网页版刷新后的表现一致。
        var attachExpanded by remember(post) { mutableStateOf(false) }
        // 图片尺寸回写的落点：这一楼的 tid/pid + 尺寸表（楼层对象里那张表的同一实例）。
        // post 换了就重建，楼层 View 被 RecyclerView 复用时不至于把尺寸写到上一楼头上。
        val imageSizeSink = remember(post) {
            post?.let { AstImageSizeSink(it.tid, it.pid, it.imageSizes) }
        }

        MaterialTheme(colorScheme = scheme) {
            CompositionLocalProvider(
                LocalContentColor provides textColor,
                LocalImageSizeSink provides imageSizeSink,
            ) {
                if (post != null) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        // 对应 WebView 模板的 div.title：只加粗，字号与正文一致
                        post.subject?.let { subject ->
                            Text(
                                text = subject,
                                style = contentStyle.copy(fontWeight = FontWeight.Bold),
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }

                        NgaAstContent(
                            document = post.content,
                            textStyle = contentStyle,
                            baseFontPx = contentSize.value,
                            emoticonSize = emoticonSize,
                        )

                        CommentsBlock(post.comments, contentStyle)
                        AttachmentBlock(
                            attachments = post.attachments,
                            textStyle = contentStyle,
                            expanded = attachExpanded,
                            onExpand = { attachExpanded = true },
                        )
                        HotReplyBlock(post.hotReplies, contentStyle, post.tid)

                        if (PhoneConfiguration.getInstance().isShowSignature && post.signature != null) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                                    .height(0.5.dp)
                                    .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                            )
                            CompositionLocalProvider(
                                LocalContentColor provides textColor.copy(alpha = 0.65f)
                            ) {
                                NgaAstContent(
                                    document = post.signature,
                                    contentPadding = 8.dp,
                                    textStyle = signatureStyle,
                                    baseFontPx = signatureSize,
                                    emoticonSize = emoticonSize,
                                )
                            }
                        }

                        post.vote?.let { VoteBlock(it, contentStyle) }
                        Spacer(modifier = Modifier.height(4.dp))
                    }
                }
            }
        }
    }

    fun setPost(value: NgaAstPost?) {
        currentPost = value
    }

    fun setDocument(value: NgaDocument?) {
        currentPost = value?.let { NgaAstPost(it, null) }
    }

    /**
     * 第一次把内容真正画到屏幕上的回调，只触发一次。
     *
     * 原生楼层没有 WebView 的 onPageCommitVisible，撤 loading 时如果没有这个信号，
     * 就只能等外层 Fragment 的兜底超时，缓存命中的帖子会白白多等近一秒。
     */
    private var firstDrawListener: Runnable? = null

    fun setOnFirstDrawListener(listener: Runnable?) {
        firstDrawListener = listener
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        val listener = firstDrawListener ?: return
        firstDrawListener = null
        listener.run()
    }
}
