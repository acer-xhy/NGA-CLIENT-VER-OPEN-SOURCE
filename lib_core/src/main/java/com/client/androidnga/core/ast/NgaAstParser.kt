package com.client.androidnga.core.ast

import com.client.androidnga.core.image.NgaImageSize

/**
 * 把 NGA BBCode 解析成 [NgaNode] 树。
 *
 * 这里是阶段 0 的独立解析器：先不接入现有 WebView 管线，
 * 用真实标签形态把边界行为固定下来，再逐步替换渲染层。
 */
object NgaAstParser {

    private const val MAX_DEPTH = 32

    private val KNOWN_TAGS = setOf(
        "_divider", "_mnga", "album", "align", "attach", "b", "bili", "bilibili",
        "br", "code", "collapse", "color", "comment", "crypt", "customachieve",
        "del", "dice", "flash", "font", "h", "hip", "hr", "i", "img", "item",
        "list", "noimg", "pid", "quote", "randomblock", "s", "size", "stripbr",
        "style", "table", "td", "th", "tid", "tr", "u", "uid", "url", "video",
        "audio", "vote", "*"
    )

    private val URL_TAGS = setOf("url", "link")
    private val MEDIA_TAGS = setOf("flash", "video", "audio")

    private val ENTITY_REGEX = Regex("&#(x?)([0-9a-fA-F]+);")

    private sealed class Token {
        data class Start(val tag: String, val attrRaw: String, val raw: String) : Token()
        data class Close(val tag: String, val raw: String) : Token()
        data class Sticker(val name: String, val raw: String) : Token()
        data class Mention(val name: String, val raw: String) : Token()
    }

    private class Frame(
        val tag: String,
        val attrRaw: String = "",
        val attributes: Map<String, String> = emptyMap(),
        val flags: List<String> = emptyList()
    ) {
        val children = mutableListOf<NgaNode>()
    }

    /**
     * 解析入口。即使输入为空或解析失败，也返回一个可渲染的文档；
     * 解析异常不会抛出到调用方。
     */
    fun parse(raw: String?): NgaDocument {
        if (raw.isNullOrEmpty()) {
            return NgaDocument(raw.orEmpty(), emptyList())
        }

        val text = unescape(raw)
            .replace("\r\n", "\n")
            .replace('\r', '\n')

        val root = Frame("")
        val stack = ArrayDeque<Frame>()
        stack.addLast(root)

        var index = 0
        while (index < text.length) {
            val brEnd = brEnd(text, index)
            if (brEnd > index) {
                stack.last().children.add(NgaNode.Break())
                index = brEnd
                continue
            }

            if (text[index] == '[') {
                val close = text.indexOf(']', index + 1)
                if (close > index + 1) {
                    val inside = text.substring(index + 1, close).trim()
                    val rawTag = text.substring(index, close + 1)
                    val token = tokenOf(inside, rawTag)
                    if (token != null) {
                        when (token) {
                            is Token.Sticker -> stack.last().children.add(NgaNode.Sticker(token.name))
                            is Token.Mention -> stack.last().children.add(NgaNode.Mention(token.name))
                            is Token.Close -> handleClose(stack, token.tag, token.raw)
                            is Token.Start -> {
                                // 未知标签且后面没有闭合标签时，按普通文本处理，
                                // 避免把 [Q]、[1003] 这类正文误当标签。
                                if (token.tag !in KNOWN_TAGS) {
                                    val hasClose = hasClosingTag(text, close + 1, token.tag)
                                    if (!hasClose) {
                                        appendText(stack.last(), rawTag)
                                        index = close + 1
                                        continue
                                    }
                                }
                                handleStart(stack, token)
                            }
                        }
                        index = close + 1
                        continue
                    }
                }
                // 不是合法标签，当作普通字符
                appendText(stack.last(), "[")
                index++
                continue
            }

            val next = nextSpecial(text, index)
            if (next <= index) {
                appendText(stack.last(), text[index].toString())
                index++
            } else {
                appendText(stack.last(), text.substring(index, next))
                index = next
            }
        }

        while (stack.size > 1) {
            closeTop(stack)
        }

        return NgaDocument(raw, root.children)
    }

    private fun handleStart(stack: ArrayDeque<Frame>, token: Token.Start) {
        val tag = token.tag
        if (tag == "br" || tag == "stripbr" || tag == "hr") {
            stack.last().children.add(NgaNode.Break())
            return
        }
        if (tag == "*") {
            // NGA 的列表项既可能写成 [*]文本[/*]，也可能直接 [*]文本[*]文本。
            // 遇到新的 * 时先收口上一项，再开一个新的项帧，避免正文挂到 list 上。
            if (stack.last().tag == "*") {
                closeTop(stack)
            }
            stack.addLast(Frame(tag = "*"))
            return
        }
        if (stack.size - 1 >= MAX_DEPTH) {
            appendText(stack.last(), token.raw)
            return
        }
        stack.addLast(
            Frame(
                tag = tag,
                attrRaw = token.attrRaw,
                attributes = parseAttributes(tag, token.attrRaw),
                flags = parseFlags(token.attrRaw)
            )
        )
    }

    private fun handleClose(stack: ArrayDeque<Frame>, tag: String, rawTag: String) {
        val matchIndex = stack.indexOfLast { it.tag == tag }
        if (matchIndex <= 0) {
            // 没有对应开始标签：已知标签的游离关闭标签丢弃，未知标签保留原文。
            if (tag !in KNOWN_TAGS) {
                appendText(stack.last(), rawTag)
            }
            return
        }

        // 关闭外层标签时，先把中间未闭合的内层标签按“自动闭合”处理，
        // 再把外层标签收口。这样不会让内层未闭合标签吞掉父级的关闭标签。
        while (stack.lastIndex > matchIndex) {
            closeTop(stack)
        }
        val frame = stack.removeLast()
        stack.last().children.add(buildNode(frame))
    }

    private fun closeTop(stack: ArrayDeque<Frame>) {
        if (stack.size <= 1) return
        val frame = stack.removeLast()
        stack.last().children.add(buildNode(frame))
    }

    private fun buildNode(frame: Frame): NgaNode {
        if (frame.tag == "img") {
            val url = extractText(frame.children).trim()
            if (isLikelyUrl(url)) {
                val declaredWidth = intOrNull(frame.attributes["width"] ?: frame.flags.firstOrNull { it.startsWith("width=") })
                val declaredHeight = intOrNull(frame.attributes["height"] ?: frame.flags.firstOrNull { it.startsWith("height=") })
                // 标签上没写全宽高时，从附件文件名里编码的数字补上（见 [NgaImageSize]）。
                // 这一步把尺寸固定在「解析」阶段，渲染层首帧就能按最终高度排版，
                // 不用等 Glide 把 intrinsic 尺寸回来——那正是滚动中 item 长高、锚点被拉回去的根源。
                val encoded = if (declaredWidth != null && declaredHeight != null) null else NgaImageSize.fromUrl(url)
                return NgaNode.Image(
                    url = url,
                    width = declaredWidth ?: encoded?.get(0),
                    height = declaredHeight ?: encoded?.get(1)
                )
            }
        }

        if (frame.tag in MEDIA_TAGS) {
            val url = extractText(frame.children).trim()
            if (isLikelyUrl(url)) {
                return NgaNode.Media(url, mediaKind(frame))
            }
        }

        return NgaNode.Tagged(
            tag = frame.tag,
            attrRaw = frame.attrRaw,
            attributes = frame.attributes,
            flags = frame.flags,
            children = frame.children.toList()
        )
    }

    private fun mediaKind(frame: Frame): MediaKind {
        val type = frame.attributes["type"]?.lowercase()
            ?: frame.attrRaw.removePrefix("=").lowercase()
        return when {
            type == "audio" -> MediaKind.AUDIO
            type == "video" -> MediaKind.VIDEO
            frame.tag == "audio" -> MediaKind.AUDIO
            frame.tag == "video" -> MediaKind.VIDEO
            else -> MediaKind.LINK
        }
    }

    private fun parseAttributes(tag: String, attrRaw: String): Map<String, String> {
        if (attrRaw.isBlank()) return emptyMap()

        // NGA 的表格单元格有两种写法，都不是 key=value：
        //   [td30] / [td1]                —— 只有宽度
        //   [td colspan2 width30]         —— 空格分隔的 flag
        // 统一在这里归一成 attributes，渲染层才能按同一套键取值。
        if (tag == "td" || tag == "th") {
            parseTableAttributes(attrRaw)?.let { return it }
        }

        if (attrRaw.startsWith("=")) {
            val value = attrRaw.substring(1).trim()
            return when (tag) {
                in URL_TAGS -> mapOf("href" to value)
                "color" -> mapOf("color" to value)
                "size" -> mapOf("size" to value)
                "font" -> mapOf("font" to value)
                "align" -> mapOf("align" to value)
                "collapse" -> mapOf("title" to value)
                in MEDIA_TAGS -> mapOf("type" to value)
                "pid" -> mapOf("pid" to value)
                "tid" -> mapOf("tid" to value)
                "uid" -> mapOf("uid" to value)
                "list" -> mapOf("type" to value)
                else -> mapOf("value" to value)
            }
        }

        val result = linkedMapOf<String, String>()
        attrRaw.split(Regex("\\s+")).forEach { token ->
            if (token.isEmpty()) return@forEach
            val eq = token.indexOf('=')
            if (eq > 0) {
                result[token.substring(0, eq)] = token.substring(eq + 1)
            }
        }
        return result
    }

    private fun parseFlags(attrRaw: String): List<String> {
        if (attrRaw.isBlank() || attrRaw.startsWith("=")) return emptyList()
        return attrRaw.split(Regex("\\s+")).filter { it.isNotBlank() && !it.contains('=') }
    }

    private val TABLE_ATTR_REGEX = Regex("(colspan|rowspan|width)\\s*=?\\s*(\\d+)", RegexOption.IGNORE_CASE)

    /**
     * 把 `[td ...]` 后面那串归一成 attributes。
     * 返回 null 表示不是表格写法，交给通用的 key=value 分支。
     */
    private fun parseTableAttributes(attrRaw: String): Map<String, String>? {
        if (attrRaw.isBlank()) return emptyMap()
        if (attrRaw.startsWith("=")) return null

        val result = linkedMapOf<String, String>()
        var matched = false
        attrRaw.split(Regex("\\s+")).forEach { token ->
            if (token.isEmpty()) return@forEach
            val direct = TABLE_ATTR_REGEX.matchEntire(token)
            if (direct != null) {
                result[direct.groupValues[1].lowercase()] = direct.groupValues[2]
                matched = true
            } else if (token.all { it.isDigit() }) {
                result["width"] = token
                matched = true
            }
        }
        return if (matched) result else null
    }

    private fun tokenOf(inside: String, raw: String): Token? {
        if (inside.isEmpty()) return null

        if (inside.startsWith("/")) {
            val tag = canonicalTag(inside.substring(1).trim().substringBefore(' ').lowercase())
            if (tag.isEmpty()) return null
            return Token.Close(tag, raw)
        }

        if (inside.startsWith("s:")) {
            return Token.Sticker(inside.substring(2).trim(), raw)
        }
        // 兼容不带 s: 前缀的写法，例如 [ac:笑哭]、[a2:笑]。
        if (inside.matches(Regex("(ac|a2|ng|pst|dt|pg):.*"))) {
            return Token.Sticker(inside.trim(), raw)
        }
        if (inside.startsWith("@")) {
            return Token.Mention(inside.substring(1).trim(), raw)
        }

        var nameEnd = inside.length
        for (i in inside.indices) {
            val c = inside[i]
            if (c == '=' || c.isWhitespace()) {
                nameEnd = i
                break
            }
        }
        if (nameEnd <= 0) return null

        var tag = inside.substring(0, nameEnd).lowercase()
        var attrRaw = inside.substring(nameEnd).trim()

        // [td1]、[td20] 统一成 td，数字部分作为宽度参数保留。
        if (tag.length > 2 && tag.startsWith("td") && tag.substring(2).all { it.isDigit() }) {
            val width = tag.substring(2)
            attrRaw = if (attrRaw.isEmpty()) width else "$width $attrRaw"
            tag = "td"
        }
        tag = canonicalTag(tag)
        return Token.Start(tag, attrRaw, raw)
    }

    private fun canonicalTag(tag: String): String {
        return when (tag) {
            "td1", "td2", "td3", "td4", "td5", "td6", "td7", "td8", "td9" -> "td"
            else -> tag
        }
    }

    private fun hasClosingTag(text: String, from: Int, tag: String): Boolean {
        val close = "[/$tag]"
        return text.indexOf(close, from, ignoreCase = true) >= 0
    }

    private fun brEnd(text: String, index: Int): Int {
        if (index >= text.length || text[index] != '<') return -1
        if (!text.regionMatches(index, "<br", 0, 3, ignoreCase = true)) return -1
        val after = index + 3
        if (after < text.length && text[after] !in charArrayOf('>', '/', ' ', '\t', '\n')) {
            return -1
        }
        val end = text.indexOf('>', after)
        return if (end >= 0) end + 1 else -1
    }

    private fun nextSpecial(text: String, from: Int): Int {
        var i = from
        while (i < text.length) {
            if (text[i] == '[') return i
            if (text[i] == '<' && brEnd(text, i) > i) return i
            i++
        }
        return text.length
    }

    private fun appendText(frame: Frame, value: String) {
        if (value.isEmpty()) return
        val parts = value.split('\n')
        for ((index, part) in parts.withIndex()) {
            if (part.isNotEmpty()) {
                frame.children.add(NgaNode.Text(part))
            }
            if (index < parts.lastIndex) {
                frame.children.add(NgaNode.Break())
            }
        }
    }

    private fun extractText(nodes: List<NgaNode>): String {
        val builder = StringBuilder()
        nodes.forEach { node ->
            when (node) {
                is NgaNode.Text -> builder.append(node.text)
                is NgaNode.Break -> builder.append('\n')
                is NgaNode.Tagged -> builder.append(extractText(node.children))
                is NgaNode.Sticker -> builder.append("[s:").append(node.name).append(']')
                is NgaNode.Mention -> builder.append("[@").append(node.name).append(']')
                is NgaNode.Image -> builder.append(node.url)
                is NgaNode.Media -> builder.append(node.url)
            }
        }
        return builder.toString()
    }

    private fun intOrNull(value: String?): Int? {
        if (value == null) return null
        return value.substringAfterLast('=').toIntOrNull()
    }

    /**
     * 未闭合的 [img]/[flash] 会把后续正文一起吞进来。
     * 这里做一个轻量校验：只有像地址的内容才升级成 Image/Media，
     * 否则保留成普通 Tagged 节点，正文不会丢。
     */
    private fun isLikelyUrl(value: String): Boolean {
        if (value.isEmpty() || value.length > 500) return false
        if (value.any { it == '\n' || it == '[' || it == ']' }) return false
        return value.startsWith("http://") ||
            value.startsWith("https://") ||
            value.startsWith("file://") ||
            value.startsWith("content://") ||
            value.startsWith("//") ||
            value.startsWith("/") ||
            value.startsWith("./") ||
            value.startsWith("../") ||
            value.startsWith("data:") ||
            value.startsWith("mon_") ||
            value.startsWith("attachments/")
    }

    /**
     * NGA 正文里常见 &amp;、&lt;、数字实体和双重转义。
     * 做两轮，兼容 &amp;#160; 这种写法。
     */
    fun unescape(raw: String): String {
        var result = raw
        repeat(2) {
            result = result
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&apos;", "'")
                .replace("&#39;", "'")
                .replace("&nbsp;", "\u00A0")
            result = ENTITY_REGEX.replace(result) { match ->
                val hex = match.groupValues[1] == "x"
                val code = match.groupValues[2].toIntOrNull(if (hex) 16 else 10)
                if (code != null && code in 0..0x10FFFF) {
                    String(Character.toChars(code))
                } else {
                    match.value
                }
            }
        }
        return result
    }
}
