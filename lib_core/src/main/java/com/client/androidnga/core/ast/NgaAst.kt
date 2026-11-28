package com.client.androidnga.core.ast

/**
 * NGA 正文的轻量 AST。
 *
 * 设计目标：
 * 1. 只描述语义，不描述 HTML/CSS；
 * 2. 保留原始标签和属性，渲染层可以按能力降级；
 * 3. 解析失败时不丢正文。
 */
sealed class NgaNode {

    data class Text(val text: String) : NgaNode()

    data class Break(val count: Int = 1) : NgaNode()

    /**
     * 通用标签节点。
     *
     * [tag] 已统一为小写；[td1] 这类写法会归一成 [td]。
     * [attrRaw] 保留标签后的原始属性串，方便 [style]/[fixsize] 这类复杂标签做降级。
     * [attributes] 是 key=value 形式的属性；[flags] 是无等号的参数。
     */
    data class Tagged(
        val tag: String,
        val attrRaw: String = "",
        val attributes: Map<String, String> = emptyMap(),
        val flags: List<String> = emptyList(),
        val children: List<NgaNode> = emptyList()
    ) : NgaNode()

    data class Sticker(val name: String) : NgaNode()

    data class Mention(val name: String) : NgaNode()

    data class Image(
        val url: String,
        val width: Int? = null,
        val height: Int? = null
    ) : NgaNode()

    data class Media(val url: String, val kind: MediaKind) : NgaNode()
}

enum class MediaKind {
    VIDEO,
    AUDIO,
    LINK
}

data class NgaDocument(
    val raw: String,
    val nodes: List<NgaNode>,
    val error: String? = null
)
