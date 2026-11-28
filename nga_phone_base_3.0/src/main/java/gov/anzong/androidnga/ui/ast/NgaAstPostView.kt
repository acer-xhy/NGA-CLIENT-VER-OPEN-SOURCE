package gov.anzong.androidnga.ui.ast

import android.content.Context
import android.util.AttributeSet
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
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
        val base = if (night) darkColorScheme() else lightColorScheme()
        val scheme = base.copy(primary = accent, tertiary = accent)
        val textColor = colorResource(R.color.web_text_color)
        val contentSize = PhoneConfiguration.getInstance().topicContentSize.sp
        val contentStyle = MaterialTheme.typography.bodyMedium.copy(
            fontSize = contentSize,
            lineHeight = (contentSize.value * 1.4f).sp
        )
        val signatureSize = (contentSize.value - 2f).coerceAtLeast(12f)
        val signatureStyle = MaterialTheme.typography.bodySmall.copy(
            fontSize = signatureSize.sp,
            lineHeight = (signatureSize * 1.4f).sp
        )
        val post = currentPost

        MaterialTheme(colorScheme = scheme) {
            CompositionLocalProvider(LocalContentColor provides textColor) {
                if (post != null) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        NgaAstContent(post.content, textStyle = contentStyle)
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
                                    post.signature,
                                    contentPadding = 8.dp,
                                    textStyle = signatureStyle
                                )
                            }
                        }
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
}
