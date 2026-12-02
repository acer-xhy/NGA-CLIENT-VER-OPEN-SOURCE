package com.justwen.androidnga.ui.compose.widget

import android.graphics.drawable.Drawable
import android.view.ViewGroup
import android.widget.ImageView
import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.viewinterop.AndroidView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.load.engine.GlideException
import com.bumptech.glide.request.RequestListener
import com.bumptech.glide.request.target.Target

/**
 * Compose 里复用 Glide 的 View API，避免引入仍处于 beta 的 glide-compose。
 *
 * 这里刻意不做自定义 Transition：列表/网格里大量图片同时淡入容易掉帧。
 *
 * @param requestSizeKey 参与请求键的布局尺寸标识。传了它，尺寸从占位值校正到最终值时
 *        会重发请求，按新的目标尺寸解码（否则图像被按占位尺寸采样，显示会发虚）。
 *        不传就与以前完全一致。
 * @param onResourceReady 图片真正就绪时回调 intrinsic 宽高。**在主线程回调**
 *        （`into(view)` 从主线程发起，Glide 的 RequestListener 跟随该线程）。
 *        回调本身不参与请求键，lambda 重组不会重启请求。
 * @param onLoadFailed 加载失败回调，同样在主线程。
 */
@Composable
fun GlideAsyncImage(
    model: Any?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    @DrawableRes placeholderRes: Int? = null,
    @DrawableRes errorRes: Int? = null,
    contentScale: ContentScale = ContentScale.Crop,
    diskCacheStrategy: DiskCacheStrategy = DiskCacheStrategy.AUTOMATIC,
    requestSizeKey: Any? = null,
    onResourceReady: ((intrinsicWidth: Int, intrinsicHeight: Int) -> Unit)? = null,
    onLoadFailed: (() -> Unit)? = null,
) {
    // 回调只放最新引用，不进请求键：尺寸回写会改 Compose 状态、进而重组，
    // 若 lambda 参与键，每次重组都会把请求重发一遍
    val latestOnReady by rememberUpdatedState(onResourceReady)
    val latestOnFailed by rememberUpdatedState(onLoadFailed)
    AndroidView(
        modifier = modifier,
        factory = { viewContext ->
            ImageView(viewContext).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                adjustViewBounds = false
            }
        },
        update = { imageView ->
            imageView.contentDescription = contentDescription
            val requestKey = GlideImageRequestKey(
                model = model,
                placeholderRes = placeholderRes,
                errorRes = errorRes,
                contentScale = contentScale,
                diskCacheStrategy = diskCacheStrategy,
                requestSizeKey = requestSizeKey,
            )
            if (imageView.tag != requestKey) {
                imageView.tag = requestKey
                imageView.scaleType = contentScale.toImageViewScaleType()

                val request = Glide.with(imageView)
                    .load(model)
                    .diskCacheStrategy(diskCacheStrategy)
                    .listener(object : RequestListener<Drawable> {
                        // 返回 false 表示不拦截：正常交给 target 显示
                        override fun onLoadFailed(
                            e: GlideException?,
                            model: Any?,
                            target: Target<Drawable>,
                            isFirstResource: Boolean,
                        ): Boolean {
                            latestOnFailed?.invoke()
                            return false
                        }

                        override fun onResourceReady(
                            resource: Drawable,
                            model: Any,
                            target: Target<Drawable>,
                            dataSource: DataSource,
                            isFirstResource: Boolean,
                        ): Boolean {
                            latestOnReady?.invoke(resource.intrinsicWidth, resource.intrinsicHeight)
                            return false
                        }
                    })

                placeholderRes?.let { request.placeholder(it) }
                errorRes?.let { request.error(it) }

                request.into(imageView)
            }
        },
        onRelease = { imageView ->
            // 只清请求键标记。Glide 的 ViewTarget 在 view 离开窗口时自己会 clear，
            // 这里再调 Glide.with(...).clear() 反而可能撞上已销毁的 Activity
            imageView.tag = null
        }
    )
}

private data class GlideImageRequestKey(
    val model: Any?,
    val placeholderRes: Int?,
    val errorRes: Int?,
    val contentScale: ContentScale,
    val diskCacheStrategy: DiskCacheStrategy,
    val requestSizeKey: Any?,
)

private fun ContentScale.toImageViewScaleType(): ImageView.ScaleType = when (this) {
    ContentScale.Crop -> ImageView.ScaleType.CENTER_CROP
    ContentScale.Fit, ContentScale.FillWidth, ContentScale.FillHeight ->
        ImageView.ScaleType.FIT_CENTER
    ContentScale.FillBounds -> ImageView.ScaleType.FIT_XY
    ContentScale.Inside -> ImageView.ScaleType.CENTER_INSIDE
    ContentScale.None -> ImageView.ScaleType.CENTER
    else -> ImageView.ScaleType.FIT_CENTER
}
