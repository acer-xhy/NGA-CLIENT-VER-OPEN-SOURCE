package com.client.androidnga.core.image

/**
 * NGA 图床地址的唯一权威来源。
 *
 * 图床历史上迁过两次：`img*.ngacn.cc` → `img*.nga.178.com` → `img*.nga.cn`。每次迁移
 * 都因为域名字符串散落在各解码器、模板和渲染策略里，要全仓库搜一遍才改得干净。
 * 新增代码一律从这里取，不要再自己持有域名字符串。
 *
 * **按路径族分主机**，不能一刀切：
 * - `/attachments/`（附件、正文图）由 [ATTACH_HOST] 提供；这是实测 http / https 双通的源。
 * - `/ngabbs/post/smile/`（表情）由 [ICON_HOST] 提供，`img.nga.cn` 对该路径返回 404。
 * - [IMG9_BASE_URL] 是备用附件源，**只支持明文 HTTP**：它的 https 会稳定返回 NGA 自己的
 *   404 页面，不要为了整齐改成 https。
 *
 * 需要注意的边界：解析 `_ATTACH_BASE_VIEW` 时如果服务端直接给了退役域名，
 * [com.client.androidnga.core.parse.ThreadInfoParse.parseAttachHost] 只会把域名取出来、
 * 原样沿用，不会映射回现役主机。是否需要映射属另一个决定，改动前要先验证老附件在
 * 现役主机上是否仍然可取，不要在这里顺手改掉。
 */
object NgaImageHost {

    /** 附件与正文图默认主机。 */
    const val ATTACH_HOST = "img.nga.cn"

    /** 附件基址，与网页 `<head>` 里 `__ATTACH_BASE_VIEW` 的默认值一致。 */
    const val ATTACH_BASE_VIEW = "$ATTACH_HOST/attachments"

    /** 图标与表情族主机；表情路径只有这一台提供。 */
    const val ICON_HOST = "img4.nga.cn"

    /** 论坛图标基址。 */
    const val ICON_BASE_URL = "http://$ICON_HOST/ngabbs/nga_classic/f/app/"

    /** 备用附件源，仅明文 HTTP 可用。 */
    const val IMG9_BASE_URL = "http://img9.nga.cn"
}
