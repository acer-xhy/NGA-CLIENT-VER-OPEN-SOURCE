package com.justwen.androidnga.ui.compose.widget

import android.view.ViewGroup
import android.widget.ImageView
import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.viewinterop.AndroidView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy

/**
 * Compose 里复用 Glide 的 View API，避免引入仍处于 beta 的 glide-compose。
 *
 * 这里刻意不做自定义 Transition：列表/网格里大量图片同时淡入容易掉帧。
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
) {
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
            )
            if (imageView.tag != requestKey) {
                imageView.tag = requestKey
                imageView.scaleType = contentScale.toImageViewScaleType()

                val request = Glide.with(imageView)
                    .load(model)
                    .diskCacheStrategy(diskCacheStrategy)

                placeholderRes?.let { request.placeholder(it) }
                errorRes?.let { request.error(it) }

                request.into(imageView)
            }
        },
        onRelease = { imageView ->
            // 页面销毁或 Composable 离开组合时释放 Target，避免 Bitmap 被无谓占用。
            imageView.tag = null
            Glide.with(imageView.context.applicationContext).clear(imageView)
        }
    )
}

private data class GlideImageRequestKey(
    val model: Any?,
    val placeholderRes: Int?,
    val errorRes: Int?,
    val contentScale: ContentScale,
    val diskCacheStrategy: DiskCacheStrategy,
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
