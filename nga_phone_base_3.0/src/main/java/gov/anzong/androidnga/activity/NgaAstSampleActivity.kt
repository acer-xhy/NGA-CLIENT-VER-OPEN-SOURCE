package gov.anzong.androidnga.activity

import android.graphics.Color

import android.os.Bundle


import android.view.MenuItem
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

import com.client.androidnga.core.data.html.AttachmentData
import com.client.androidnga.core.data.model.ThreadPostInfo
import com.client.androidnga.core.image.NgaImageHost
import gov.anzong.androidnga.core.HtmlConvertFactory
import gov.anzong.androidnga.service.HtmlConfigService
import gov.anzong.androidnga.ui.ast.NgaAstPostView
import gov.anzong.androidnga.ui.ast.NgaAstRenderPolicy
import sp.phone.common.PhoneConfiguration
import sp.phone.view.webview.LocalWebView

/**
 * 正文渲染样张（调试用）。
 *
 * 目的一是逐个核对 A / B 级的版式，二是看「原生楼层」和「回退到 WebView 的楼层」
 * 混在同一个列表里会不会明显割裂。
 *
 * 每个样本走的是和真实列表完全相同的判断与渲染调用：
 * [NgaAstRenderPolicy.parsePostIfSupported] 决定走原生还是 WebView，
 * 走 WebView 时用的也是 [HtmlConvertFactory] 生成的同一份 HTML。
 * 所以这里看到的割裂感就是线上会看到的割裂感，不是另做一套。
 */
class NgaAstSampleActivity : AppCompatActivity() {

    private val config = HtmlConfigService()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // 应用主题自带 windowActionBar，再 setSupportActionBar 会直接抛
        // IllegalStateException，所以这里直接用主题给的 ActionBar。
        supportActionBar?.title = "正文渲染样张"
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.setDisplayShowHomeEnabled(true)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
        }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(32))
        }
        val scroll = ScrollView(this).apply {
            addView(content, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)

        samples().forEachIndexed { index, sample -> addSample(content, index, sample) }
        addMixedSection(content)
        addCompareSection(content)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) {
            finish()
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    private data class Sample(
        val title: String,
        val expect: String,
        val raw: String,
        val configure: (ThreadPostInfo) -> Unit = {},
    )

    private fun samples(): List<Sample> = listOf(
        Sample(
            title = "1. 纯文本 + 行内样式",
            expect = "原生",
            raw = "这是第一段，只用来核对行距和段距。\n" +
                "第二段带[b]粗体[/b]、[color=red]红色[/color]、[color=#3181f4]十六进制色[/color]、[size=120%]放大到 120%[/size]。\n" +
                "第三段带[url=https://bbs.nga.cn]一个链接[/url]，还有[uid=12345]某个用户[/uid]和[@版务]。\n" +
                "\n" +
                "空一行之后的第四段，用来对比空行高度是不是和 WebView 一致。"
        ),
        Sample(
            title = "2. 引用块",
            expect = "原生",
            raw = "引用之前的一段话。\n" +
                "[quote]这是被引用的一段，里面有[b]粗体[/b]。\n" +
                "引用里还有第二行。[/quote]\n" +
                "引用之后的一段话。"
        ),
        Sample(
            title = "3. 图片（按原始比例，小图不放大）",
            expect = "原生",
            raw = "图片上面一行。\n" +
                "[img]file:///android_asset/ic_offline_image.png[/img]\n" +
                "图片下面一行。"
        ),
        Sample(
            title = "4. 表格（colspan + width）",
            expect = "原生",
            // 表格必须是单行：ForumBasicDecoder 的 [table](.*?)[/table] 没开 DOTALL，
            // 里面一换行就整体不匹配了。
            raw = "表格前面一行。\n" +
                "[table][tr][td colspan1 width40]第一列[/td][td colspan1 width60]第二列[/td][/tr]" +
                "[tr][td colspan2]跨两列的单元格[/td][/tr]" +
                "[tr][td]左[/td][td]右[/td][/tr][/table]\n" +
                "表格后面一行。"
        ),
        Sample(
            title = "5. 折叠 + 代码块",
            expect = "原生",
            raw = "[collapse=点我展开]折叠里的内容[/collapse]\n" +
                "[code]int a = 1;\n" +
                "int b = 2;[/code]"
        ),
        Sample(
            title = "6. 楼中楼 + 附件 + 投票",
            expect = "原生",
            raw = "这一楼同时带评论、附件和投票。",
            configure = { row ->
                row.comments.addAll(
                    listOf(
                        comment("评论者甲", "2026-11-29 10:12", "第一条评论的内容。"),
                        comment("评论者乙", "2026-11-29 10:20", "第二条评论，带[color=red]颜色[/color]。"),
                    )
                )
                row.attachInfo = listOf(
                    AttachmentData().apply {
                        attachUrl = "2026/11/29/abc123.jpg"
                        attachmentHost = NgaImageHost.ATTACH_HOST
                        thumb = "1"
                    },
                    AttachmentData().apply {
                        attachUrl = "2026/11/29/voice.mp3"
                        attachmentHost = NgaImageHost.ATTACH_HOST
                    }
                )
                row.vote = "type~1~1~选项甲~_1~10,5~2~选项乙~_2~7,3"
            }
        ),
        Sample(
            title = "7. C 级：rowspan 表格",
            expect = "WebView 回退",
            raw = "带跨行单元格的表格：\n" +
                "[table][tr][td rowspan2 width40]跨两行[/td][td]右上[/td][/tr][tr][td]右下[/td][/tr][/table]\n" +
                "表格后面一行。"
        ),
        Sample(
            title = "8. C 级：浮动绕排",
            expect = "WebView 回退",
            raw = "[l]左边浮动的文字块[/l]这段文字在 WebView 里应该绕在左侧浮动块的右边，原生渲染做不了文字环绕，所以整楼回退。"
        ),
        Sample(
            title = "9. C 级：指定字体族",
            expect = "WebView 回退",
            raw = "普通文字，后面是[font=楷体]指定楷体的文字[/font]，再回到普通文字。"
        ),
        Sample(
            title = "10. 表情",
            expect = "原生",
            // 真实帖子里表情是 [s:分类:名字]，分类 ac 走 assets/ac 下那套图
            raw = "表情测试：[s:ac:blink] 和 [s:ac:茶] 两个表情。"
        )
    )

    /**
     * 楼中楼的 rawContent 是 `[b]作者[/b]正文`，作者和时间由模板另一列显示，
     * 这里不要把时间再写进正文，否则会和模板里的时间重复一遍。
     */
    private fun comment(author: String, time: String, body: String): ThreadPostInfo =
        ThreadPostInfo().apply {
            this.author = author
            postDate = time
            rawContent = "[b]$author[/b]$body"
            avatarUrl = "file:///android_asset/default_avatar.png"
        }

    /**
     * 混排区：把原生楼层和 C 级回退楼层紧挨着堆在一起，
     * 专门用来看两种渲染方式在同一个列表里交替出现时会不会割裂。
     */
    private fun addMixedSection(container: LinearLayout) {
        container.addView(TextView(this).apply {
            text = "11. 混排：原生楼层与 WebView 回退楼层交替"
            textSize = 13f
            setPadding(dp(12), dp(24), dp(12), dp(8))
            setTextColor(Color.parseColor("#D00000"))
            setBackgroundColor(Color.parseColor("#FFF3E0"))
        })
        val rows = listOf(
            Sample(
                title = "1",
                expect = "原生",
                raw = "第一楼是普通文字，带[b]粗体[/b]和一个[url=https://bbs.nga.cn]链接[/url]，先当基准。\n" +
                    "第二行再加一个[color=red]红色[/color]。"
            ),
            Sample(
                title = "2",
                expect = "WebView 回退",
                raw = "这一楼带跨行表格：[table][tr][td rowspan2 width40]跨两行[/td][td]右上[/td][/tr][tr][td]右下[/td][/tr][/table]\n" +
                    "表格后面一行。"
            ),
            Sample(
                title = "3",
                expect = "原生",
                raw = "这一楼放一张图：\n[img]file:///android_asset/ic_offline_image.png[/img]\n图下面是一行说明。"
            ),
            Sample(
                title = "4",
                expect = "WebView 回退",
                raw = "[l]左侧浮动[/l]这段文字在 WebView 里会绕在浮动块右侧，原生做不了，所以整楼回退。"
            ),
            Sample(
                title = "5",
                expect = "原生",
                raw = "这一楼是折叠加代码块：\n[collapse=展开看看]折叠里的内容[/collapse]\n[code]int a = 1;[/code]"
            ),
            Sample(
                title = "6",
                expect = "WebView 回退",
                raw = "普通文字，中间是[font=楷体]楷体文字[/font]，后面再回到普通文字。"
            )
        )
        rows.forEachIndexed { index, sample -> addSample(container, index, sample, compact = true) }
    }

    /**
     * 表情尺寸对照：同一段 BBCode 上下各渲染一遍，上面原生、下面 WebView。
     *
     * WebView 侧的表情宽度并不是写死的：模板 `<body onload="modifyEmotionSize()">` 会让
     * script.js 把 `.emoticon` 的 width 统一改成 `getEmotionSize() + "px"`；原生侧用的是
     * [NgaAstPostView] 传下来的表情尺寸。两边只要有一处口径不同，真机上就会表现成
     * 「某个表情忽然变大/变小」。把两份摆在一起，直接量像素就能定论。
     */
    private fun addCompareSection(container: LinearLayout) {
        container.addView(TextView(this).apply {
            text = "12. 表情尺寸对照：同一段 BBCode，上原生 / 下 WebView"
            textSize = 13f
            setPadding(dp(12), dp(24), dp(12), dp(8))
            setTextColor(Color.parseColor("#D00000"))
            setBackgroundColor(Color.parseColor("#FFF3E0"))
        })

        val phone = PhoneConfiguration.getInstance()
        container.addView(TextView(this).apply {
            text = "配置：表情 ${phone.emoticonSize}、正文 ${phone.topicContentSize}、" +
                "WebView 字号 ${phone.webViewTextZoom}%、density ${resources.displayMetrics.density}"
            textSize = 11f
            setPadding(dp(12), dp(4), dp(12), dp(8))
            setTextColor(Color.parseColor("#666666"))
        })

        val raw = "文字前[s:a2:大哭]文字后，紧跟[s:ac:喷][s:ac:茶]两个\n" +
            "单独一行：[s:ac:goodjob]\n" +
            "其它分类：[s:ng:晕][s:pst:音乐]"

        val row = ThreadPostInfo().apply {
            pid = 999001
            tid = 1
            author = "对照"
            lou = 1
            rawContent = raw
        }
        row.formatHtml = HtmlConvertFactory.convert(row, null, config)

        container.addView(compareLabel("① 原生渲染", "#3181F4"))
        NgaAstRenderPolicy.parsePostIfSupported(row)?.let { ast ->
            container.addView(
                NgaAstPostView(this).apply {
                    setPost(ast)
                    setBackgroundColor(background())
                },
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }

        container.addView(compareLabel("② WebView 渲染（HtmlConvertFactory 同一份 HTML）", "#D00000"))
        container.addView(
            LocalWebView(this).apply {
                getWebViewClientEx().setImgUrls(row.imageUrlList)
                setBackgroundColor(background())
                setOnFirstFrameListener { requestLayout() }
                loadDataWithBaseURL(null, row.formatHtml.orEmpty(), "text/html", "utf-8", null)
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
    }

    private fun addSample(
        container: LinearLayout,
        index: Int,
        sample: Sample,
        compact: Boolean = false,
    ) {
        val row = ThreadPostInfo().apply {
            pid = 100000 + index
            tid = 1
            author = "样张"
            lou = index + 1
            rawContent = sample.raw
            sample.configure(this)
        }
        row.formatHtml = HtmlConvertFactory.convert(row, null, config)

        val ast = NgaAstRenderPolicy.parsePostIfSupported(row)
        val actual = if (ast != null) "原生" else "WebView 回退"
        val matched = actual == sample.expect

        container.addView(if (compact) compactHeader(sample, actual) else header(sample, actual, matched))

        if (ast != null) {
            val view = NgaAstPostView(this)
            view.setPost(ast)
            view.setBackgroundColor(background())
            container.addView(
                view,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            )
        } else {
            val webView = LocalWebView(this)
            webView.getWebViewClientEx().setImgUrls(row.imageUrlList)
            webView.setBackgroundColor(background())
            // 高度按内容自适应，跟列表里一样；固定高度会凭空多出一大块空白，
            // 那样就看不出真实的混排效果了。
            webView.setOnFirstFrameListener { webView.requestLayout() }
            webView.loadDataWithBaseURL(null, row.formatHtml.orEmpty(), "text/html", "utf-8", null)
            container.addView(
                webView,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }

        container.addView(TextView(this).apply {
            text = " "
            height = dp(1)
            setBackgroundColor(Color.parseColor("#33888888"))
        })
    }

    private fun header(sample: Sample, actual: String, matched: Boolean): TextView {
        val badge = if (matched) "✓ $actual" else "✗ 实际：$actual（预期：${sample.expect}）"
        return TextView(this).apply {
            text = "${sample.title}\n$badge"
            textSize = 13f
            setPadding(dp(12), dp(10), dp(12), dp(6))
            setTextColor(if (matched) Color.parseColor("#3181F4") else Color.parseColor("#D00000"))
        }
    }

    private fun compareLabel(text: String, color: String): TextView =
        TextView(this).apply {
            this.text = text
            textSize = 11f
            setPadding(dp(12), dp(8), dp(12), dp(2))
            setTextColor(Color.parseColor(color))
        }

    private fun compactHeader(sample: Sample, actual: String): TextView =
        TextView(this).apply {
            text = "第 ${sample.title} 楼 · $actual"
            textSize = 11f
            setPadding(dp(12), dp(8), dp(12), dp(2))
            setTextColor(
                if (actual == "原生") Color.parseColor("#3181F4")
                else Color.parseColor("#D00000")
            )
        }

    private fun background(): Int =
        if (isNightMode()) Color.parseColor("#1C1B1F") else Color.parseColor("#FFFBFE")

    private fun isNightMode(): Boolean =
        (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
