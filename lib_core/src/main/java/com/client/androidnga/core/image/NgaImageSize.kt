package com.client.androidnga.core.image

import com.client.androidnga.core.data.model.ImageDimension
import com.client.androidnga.core.data.model.ThreadPostInfo

/**
 * NGA 附件文件名里编码的图片宽高。
 *
 * 文件名形如 `-4qiozQ68-beydK2bT1kSg0-sg.jpg`、`-4qiozQ68-bimqZcT3cSk0-zk.jpg`：
 * `T1kS` / `T3cS` 是裁剪模式，紧跟其后的 `{宽}-{高}` 是 **36 进制**。
 * 实测核对过两张：`g0` = 16×36+0 = 576、`sg` = 28×36+16 = 1024（下载后确为 576×1024）；
 * `k0` = 720、`zk` = 35×36+20 = 1280（确为 720×1280）。
 *
 * 为什么需要它：原生正文的图片以前要等 Glide 取回 intrinsic 尺寸才开始占高度，
 * 于是含图楼层（尤其 0 楼那种一屏放不下的大图）的 item 高度会在滚动途中一路暴涨。
 * RecyclerView 每重排一次都按锚点把可见内容拉回原位，用户看到的就是
 * 「跳到某楼后往上滑，越过某层又被弹回该楼」。从文件名拿到宽高后，首帧就能按
 * 最终尺寸排版，之后高度不再变化，这条链路从源头上断掉。
 *
 * 边界：只对 `mon_*` 这类 NGA 附件生效；`user-file.nga.cn/...` 之类没有尺寸段，返回 null，
 * 调用方退回原来的「加载完再撑开」。解析出的值只用于布局占位，实际显示仍由图片本身决定。
 */
object NgaImageSize {

    /**
     * 匹配文件名末尾的 `T{裁剪模式}S{宽}-{高}.{扩展名}`。
     *
     * 必须带上 `Txx` 前缀：只写 `Sxx-yy` 会把 `user-file.nga.cn` 那种随机 hash
     * （如 `…iZjSn8-d3.jpg`）误判成 836×471。前缀也保证匹配贴着扩展名，
     * hash 段里偶然出现的同名片段不会被当成尺寸；`.medium.jpg` 这类二次后缀照样命中，
     * 因为第一个扩展名就结束了匹配。
     */
    private val SIZE_PATTERN = Regex(
        """T[0-9a-z]{2,3}S([0-9a-z]{1,4})-([0-9a-z]{1,4})\.(?:jpe?g|png|webp|gif)""",
        RegexOption.IGNORE_CASE
    )

    /**
     * 单边合理区间。
     *
     * 下限挡的是误匹配（`1x1` 这种编码不可能是真实正文图）；上限只防异常编码把布局撑到溢出，
     * 不再按「正文图不可能这么大」否决——长截图、超宽横幅都是真实存在的图，
     * WebView 侧同样按原比例占高，拦掉它们只会让原生这边失去预留高度。
     */
    private const val MIN_SIDE = 16
    private const val MAX_SIDE = 100_000

    /**
     * 返回 `[宽, 高]`（像素，单位与 HTML 的 CSS px 一致）；解析不出或数值不合理时返回 null。
     */
    fun fromUrl(url: String?): IntArray? {
        if (url.isNullOrEmpty()) {
            return null
        }
        val match = SIZE_PATTERN.find(url) ?: return null
        val width = match.groupValues[1].toIntOrNull(36) ?: return null
        val height = match.groupValues[2].toIntOrNull(36) ?: return null
        if (width < MIN_SIDE || width > MAX_SIDE || height < MIN_SIDE || height > MAX_SIDE) {
            return null
        }
        return intArrayOf(width, height)
    }

    /** 正文里的 `[img]…[/img]`；属性段（`width=` 之类）允许出现，但这里不看，只取里面的地址 */
    private val IMG_TAG = Regex(
        """\[img[^\]]*](.*?)\[/img]""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )

    /**
     * 扫一遍正文原文，把能算出尺寸的图片收成「原始 URL → 宽高」的表，写进
     * [com.client.androidnga.core.data.model.ThreadPostInfo.imageSizes] 随楼层一起存。
     *
     * 为什么用原文而不是已经解析好的 AST：解析产出的 `NgaNode.Image` 只在渲染那一刻存在，
     * 落库发生在渲染之前，那时候只有 rawContent。这里只做一次字符串扫描 + 正则，
     * 比把整段正文再跑一遍 AST 便宜得多。
     *
     * 算不出尺寸的图（`user-file.nga.cn` 这类外站图）**不进表**，留给渲染层加载完成后回写；
     * 不要塞一个 0，那会让图片占 0 高，比不占位更容易把楼层挤乱。
     *
     * @return 键是 `[img]` 里的原始地址（未补域名、未加 `.thumb.jpg`）
     */
    fun collect(rawContent: String?): Map<String, ImageDimension> {
        if (rawContent.isNullOrBlank()) return emptyMap()
        val result = mutableMapOf<String, ImageDimension>()
        for (match in IMG_TAG.findAll(rawContent)) {
            val url = match.groupValues[1].trim()
            if (url.isEmpty() || result.containsKey(url)) continue
            val size = fromUrl(url) ?: continue
            result[url] = ImageDimension(size[0], size[1])
        }
        return result
    }

    /**
     * 楼层级入口：本楼正文 + 挂在它上面的热点回复，编码尺寸并成一张表。
     *
     * 热点回复渲染在宿主楼层（0 楼）的 `LocalImageSizeSink` 下，用的是宿主楼层的尺寸表；
     * 热评自己的 `imageSizes` 没有任何渲染代码读取。所以尺寸必须并到宿主楼层，
     * 否则这部分图每次回收重建都要重新等 Glide，而且会白白撑大 `hotRepliesJson`。
     *
     * @return 可写的表，调用方直接赋给 `ThreadPostInfo.imageSizes`
     */
    fun collectForPost(post: ThreadPostInfo): MutableMap<String, ImageDimension> {
        val sizes = collect(post.rawContent).toMutableMap()
        for (reply in post.hotReplies) {
            sizes.putAll(collect(reply.rawContent))
        }
        return sizes
    }
}
