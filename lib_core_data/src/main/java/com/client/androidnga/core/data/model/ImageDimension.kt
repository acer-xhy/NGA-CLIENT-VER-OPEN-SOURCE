package com.client.androidnga.core.data.model

/**
 * 一张正文图的像素宽高，单位与 HTML 的 CSS px 一致。
 *
 * 存在的理由：原生正文按图片自身尺寸排版，而尺寸以前只有 Glide 加载完才知道，
 * 于是含图楼层的 item 高度会在滚动途中一路长高，RecyclerView 为保住锚点又把内容拉回去，
 * 表现为「跳到某楼再往上滑，越过几层又被弹回该楼」。把宽高提前算出来存下来，
 * 首帧就能按最终高度排版，整条链路从源头断掉。
 *
 * 两个来源，[ThreadPostInfo.imageSizes] 里两者的取值口径一致：
 * 1. 解析阶段从 NGA 附件文件名里编码的 36 进制宽高（绝大多数 `mon_*` 图都有）；
 * 2. 加载完成时读到的 intrinsic 尺寸（外站图这类没有编码的走这条）。
 *
 * **不允许用 0 表示「不知道」**：拿不到就不进这张表，让渲染层继续按老办法等加载完。
 * 写 0 会让图片在布局里占 0 高度，比不占位更容易把楼层挤乱。
 */
data class ImageDimension(val width: Int, val height: Int) {

    /** 只有宽高都为正才算有效；0 / 负数一律视为「没拿到」 */
    val isValid: Boolean
        get() = width > 0 && height > 0

    /** 落库用的紧凑写法 `宽,高`，读回来解析失败就当没存过 */
    fun encode(): String = "$width,$height"

    companion object {

        /** 解析 [encode] 的产物；格式不对或数值不合理时返回 null，由调用方跳过 */
        @JvmStatic
        fun decode(raw: String?): ImageDimension? {
            if (raw.isNullOrBlank()) return null
            val parts = raw.split(',')
            if (parts.size != 2) return null
            val width = parts[0].trim().toIntOrNull() ?: return null
            val height = parts[1].trim().toIntOrNull() ?: return null
            val dimension = ImageDimension(width, height)
            return if (dimension.isValid) dimension else null
        }
    }
}
