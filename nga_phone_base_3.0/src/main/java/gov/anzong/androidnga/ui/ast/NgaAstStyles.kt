package gov.anzong.androidnga.ui.ast

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp

/**
 * 原生渲染用到的样式真值。
 *
 * 所有数值都来自 WebView 侧的实际样式文件，不是估值：
 * - `lib_core/src/main/assets/html/style.css`
 * - `lib_core/src/main/assets/html/style_light.css`
 * - `lib_core/src/main/assets/html/style_dark.css`
 * - `ForumBasicDecoder` 里拼进 HTML 的内联 style
 *
 * 改这里的任何一个数值之前，先回去看对应的 css，别凭手感调。
 * CSS 的 px 在 WebView 里 1:1 映射成设备无关像素，所以这里直接当 dp / sp 用。
 */
internal object NgaAstStyles {

    /** body { font-size: 24px } */
    const val BODY_FONT_PX = 24f

    /** table.default { font-size: 21px }，注意它不跟随正文大小设置（setTextSize 已被注释） */
    const val TABLE_FONT_PX = 21f

    /** table.default { border: 1px solid #aaa }；td 另外带 border-left / border-bottom */
    val TABLE_BORDER = Color(0xFFAAAAAA)

    /** div.quote { border: 1px solid #888; padding: 10px } */
    val QUOTE_BORDER = Color(0xFF888888)

    /** style_light.css: div.quote { background-color: #E8E8E8 } */
    val QUOTE_BG_LIGHT = Color(0xFFE8E8E8)

    /** style_dark.css: div.quote { background-color: #1F2021 } */
    val QUOTE_BG_DARK = Color(0xFF1F2021)

    /** div.collapse { border: 1px solid #888; padding: 5px; margin: 5px 0 0 0 } */
    val COLLAPSE_BORDER = Color(0xFF888888)
    val COLLAPSE_PADDING = 5.dp
    val COLLAPSE_MARGIN_TOP = 5.dp

    /** html_comment_template.html: table border 1px solid #a1a1a1 / td padding 8px / img.circle 32px */
    val COMMENT_BORDER = Color(0xFFA1A1A1)
    val COMMENT_CELL_PADDING = 8.dp
    val COMMENT_AVATAR_SIZE = 32.dp

    /** ForumBasicDecoder 里 [url] / [uid] / [tid] / [pid] / [@] 统一用的链接色 */
    val LINK_COLOR = Color(0xFF3181F4)

    /** body color: light #000000 / dark #CFCFCF */
    val TEXT_LIGHT = Color(0xFF000000)
    val TEXT_DARK = Color(0xFFCFCFCF)

    /** HtmlAttachmentBuilder: border 1px solid #b9986e，文字 #6b2d25 */
    val ATTACH_BORDER = Color(0xFFB9986E)
    val ATTACH_TEXT = Color(0xFF6B2D25)

    /**
     * 热点回复气泡。
     *
     * 这块样式不在我们的 css 里，是 NGA 网页版自己的：浅米色底 + 1px 描边 + 圆角，
     * 色值按网页版实际渲染取值，夜间模式给一组同明度关系的深色。
     */
    val HOT_REPLY_BG_LIGHT = Color(0xFFFAF1DC)
    val HOT_REPLY_BG_DARK = Color(0xFF2B2A27)
    val HOT_REPLY_BORDER_LIGHT = Color(0xFFE2CBA4)
    val HOT_REPLY_BORDER_DARK = Color(0xFF4A4438)

    fun hotReplyBackground(dark: Boolean): Color =
        if (dark) HOT_REPLY_BG_DARK else HOT_REPLY_BG_LIGHT

    fun hotReplyBorder(dark: Boolean): Color =
        if (dark) HOT_REPLY_BORDER_DARK else HOT_REPLY_BORDER_LIGHT

    /** body { word-break: break-all } 对应到 Compose 就是按字符断行 */
    // Hyphens 未设置，断行交给 Compose 默认行为

    /** ul 的浏览器默认 padding-inline-start: 40px */
    val LIST_INDENT = 40.dp

    /** CSS 的 1px 边框 */
    val HAIRLINE = 1.dp

    /** 浏览器默认 button 的字号约为 13.33px */
    val BUTTON_FONT_PX = 13f

    /** 浏览器默认 button 的底色与边框 */
    val BUTTON_BG_LIGHT = Color(0xFFEFEFEF)
    val BUTTON_BG_DARK = Color(0xFF3A3A3A)
    val BUTTON_BORDER = Color(0xFF767676)

    /**
     * 当前主题是否暗色。`NgaAstPostView` 已经把 MaterialTheme 的 colorScheme
     * 按夜间模式换过，这里看 background 的亮度就能拿到同一个判断，不用再往下传参。
     */
    @Composable
    @ReadOnlyComposable
    fun isDark(): Boolean = MaterialTheme.colorScheme.background.luminance() < 0.5f

    fun quoteBackground(dark: Boolean): Color = if (dark) QUOTE_BG_DARK else QUOTE_BG_LIGHT

    fun buttonBackground(dark: Boolean): Color = if (dark) BUTTON_BG_DARK else BUTTON_BG_LIGHT
}
