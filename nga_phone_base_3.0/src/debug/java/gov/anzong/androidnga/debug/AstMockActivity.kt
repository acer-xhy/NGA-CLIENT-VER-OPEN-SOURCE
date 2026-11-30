package gov.anzong.androidnga.debug

import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.ui.unit.dp
import com.client.androidnga.core.ast.NgaAstParser
import com.client.androidnga.core.data.model.ThreadPostInfo
import gov.anzong.androidnga.ui.ast.NgaAstPost
import gov.anzong.androidnga.ui.ast.NgaAstPostView
import gov.anzong.androidnga.ui.ast.NgaAstRenderPolicy
import gov.anzong.androidnga.base.util.PreferenceUtils
import gov.anzong.androidnga.common.PreferenceKey

/**
 * Debug-only 的 AST 渲染验收页。
 *
 * 启动方式：
 * adb shell am start -n gov.anzong.androidnga.debug/gov.anzong.androidnga.debug.AstMockActivity
 *
 * 页面会把 [NgaAstMockData.cases] 全部渲染出来；顶部状态说明该 case 是否会被
 * 生产策略直接走原生，还是只做容错预览、实际会回退 WebView。
 */
class AstMockActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "AST 全类型模拟数据"
        PreferenceUtils.putData(PreferenceKey.SHOW_SIGNATURE, true)

        val scrollView = ScrollView(this)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(24))
        }
        scrollView.addView(
            column,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        val header = TextView(this).apply {
            text = "AST 全类型模拟数据 · ${NgaAstMockData.cases.size} 个 case"
            textSize = 16f
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            setPadding(0, 0, 0, dp(12))
        }
        column.addView(header)

        NgaAstMockData.cases.forEachIndexed { index, case ->
            val nativePost = NgaAstRenderPolicy.parsePostIfSupported(case.toPostInfo())

            val titleView = TextView(this).apply {
                text = case.title
                textSize = 14f
                setTypeface(Typeface.DEFAULT, Typeface.BOLD)
                setPadding(0, dp(12), 0, dp(4))
            }
            column.addView(titleView)

            val statusView = TextView(this).apply {
                text = if (nativePost != null) {
                    "原生可渲染"
                } else {
                    "策略回退 WebView；下方仅做容错预览"
                }
                textSize = 12f
                setTextColor(if (nativePost != null) Color.rgb(0, 128, 0) else Color.rgb(180, 40, 40))
                setPadding(0, 0, 0, dp(4))
            }
            column.addView(statusView)

            val previewPost = nativePost ?: NgaAstParser.parse(case.raw).let { content ->
                NgaAstPost(
                    content,
                    case.signature
                        ?.takeIf { it.isNotBlank() }
                        ?.let { NgaAstParser.parse(it) }
                )
            }
            val postView = NgaAstPostView(this).apply {
                setPost(previewPost)
            }
            column.addView(
                postView,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )

            if (index != NgaAstMockData.cases.lastIndex) {
                column.addView(
                    View(this).apply {
                        setBackgroundColor(Color.argb(40, 128, 128, 128))
                    },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                        topMargin = dp(8)
                        bottomMargin = dp(8)
                    }
                )
            }
        }

        setContentView(scrollView)
    }

    private fun NgaAstMockData.MockCase.toPostInfo(): ThreadPostInfo {
        val caseSignature = signature
        return ThreadPostInfo().apply {
            formatHtml = "<html>mock</html>"
            rawContent = raw
            signature = caseSignature
        }
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
