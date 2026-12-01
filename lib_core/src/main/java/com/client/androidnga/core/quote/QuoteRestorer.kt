package com.client.androidnga.core.quote

/**
 * 把「回复」产生的 `[b]Reply to [pid=…]…[/b]` 行还原成标准 `[quote]` 块，
 * 并在引用头里补出被引用楼层的楼号。
 *
 * 为什么需要它：接口返回的楼内 content 里只有指向被引用楼的 pid（reply_to），
 * 没有被引用楼的正文，所以客户端只画得出一行加粗的 `Reply to …`，没有引用框。
 * 网页端是靠 JS 现场补的（js_bbscode_core.js 的 contentQuoteCache：每渲染一楼就把
 * 该楼正文按 pid 存起来，遇到 Reply to 头再按 pid 取回来重写成 [quote]）。
 * 但它这个缓存只活在当前页面里：只有本次会话渲染过被引用那一楼，回头才补得出；
 * 直接打开目标页、刷新、换设备就又是一行 Reply to。所以网页上「跨页引用能显示」
 * 实际是「之前翻过那一页」，不是真的按需回源。
 * 这里做同一件事，区别是缓存放在进程内且可以持久化：解析一页之前先把这一页的楼层
 * 全部登记进池，解析时按 pid 命中就补全；命不中的记下来交给上层反查（见 QuoteBackfill）。
 *
 * 补全只改内存里的 rawContent，不写回接口原始数据（库里存的是 raw JSON），
 * 所以之后哪一次拿到了被引用楼（翻页、重新解析、缓存命中），再次渲染就能补回来。
 */
object QuoteRestorer {

    /** 引用块里展示的被引用正文长度上限，和网页端 contentQuoteCache 取 250 字对齐 */
    private const val BODY_LIMIT = 250

    /** 进程内引用池容量，超出按最久未使用淘汰 */
    private const val POOL_LIMIT = 4096

    private class Entry(val body: String, val lou: Int)

    private val pool = object : LinkedHashMap<Int, Entry>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, Entry>?): Boolean {
            return size > POOL_LIMIT
        }
    }

    /**
     * `[b]Reply to [pid=889445688,48010897,1]Reply[/pid] Post by [uid=65508867]有夜[/uid] (2026-11-30 15:48)`
     *
     * 两种真实形态都要吃下：
     * - 19 楼：`[b]…[/b]<br/>正文`，`[b]` 只包住引用头；
     * - 12 楼：`[b]…正文[/b]`，`[b]` 一路包到正文末尾（论坛网页端回复写出来的就是这个样子）。
     */
    private val REPLY_HEAD = Regex(
        "^\\s*(?:<br\\s*/?>\\s*)*\\[b\\]\\s*Reply to \\[pid=([\\d,]+)\\]Reply\\[/pid\\]" +
                "\\s*(?:\\[b\\])?Post by \\[uid=(\\d+)\\]([^\\[]*?)\\[/uid\\]\\s*\\(([^)]*)\\):?\\s*(?:\\[/b\\])?",
        setOf(RegexOption.IGNORE_CASE)
    )

    /** 不带 `[b]` 的裸头，少数客户端会这么发 */
    private val REPLY_HEAD_NO_BOLD = Regex(
        "^\\s*(?:<br\\s*/?>\\s*)*Reply to \\[pid=([\\d,]+)\\]Reply\\[/pid\\]" +
                "\\s*(?:\\[b\\])?Post by \\[uid=(\\d+)\\]([^\\[]*?)\\[/uid\\]\\s*\\(([^)]*)\\):?\\s*(?:\\[/b\\])?",
        setOf(RegexOption.IGNORE_CASE)
    )

    /** 已有的标准引用头，用来补楼号 */
    private val QUOTE_HEAD = Regex(
        "\\[quote\\]\\s*\\[pid=([\\d,]+)\\]Reply\\[/pid\\]\\s*(?:\\[b\\])?Post by \\[uid=(\\d+)\\]([^\\[]*?)\\[/uid\\]\\s*\\(([^)]*)\\):?",
        setOf(RegexOption.IGNORE_CASE)
    )

    /** 一层正文开头自带的引用块，摘被引用楼正文时要先剥掉，避免引用里套引用 */
    private val LEADING_QUOTE = Regex(
        "^\\s*(?:<br\\s*/?>\\s*)*\\[quote\\].*?\\[/quote\\]\\s*",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )

    /** 引用头后面那一串换行，重排时要先清掉，否则会和我自己补的换行叠成空行 */
    private val LEADING_BREAKS = Regex(
        "^(?:\\s*<br\\s*/?>)*\\s*",
        setOf(RegexOption.IGNORE_CASE)
    )

    /** 登记一批楼层，供之后（含其它页、其它次解析）的引用补全使用 */
    fun remember(pid: Int, lou: Int, content: String?) {
        if (pid <= 0) return
        val body = bodyOf(content)
        if (body.isEmpty()) return
        synchronized(pool) { pool[pid] = Entry(body, lou) }
    }

    /** pid 是否已经在池里（上层据此判断还要不要反查） */
    fun contains(pid: Int): Boolean = lookup(pid) != null

    /**
     * 补全一层正文：先把 `Reply to` 行展开成引用块，再给引用头补楼号。
     * 找不到被引用楼正文时原样返回，等下一次数据齐了再补。
     *
     * @param missing 收集这次没命中的被引用楼：pid → 它所在的页码（引用头 `[pid=X,tid,P]` 的第三段）。
     *                页码是发帖时写进去的，整帖按 lou 分页、删楼不移动，所以之后翻页不会变。
     */
    @JvmOverloads
    fun restore(raw: String?, missing: MutableMap<Int, Int>? = null): String? {
        if (raw.isNullOrEmpty()) return raw
        var out = raw
        if (raw.contains("Reply to", ignoreCase = true)) {
            out = expandReplyTo(raw, missing)
        }
        if (out.contains("[quote]")) {
            out = attachLou(out, missing)
        }
        return out
    }

    /** `pid,tid,page` 里的页码；没有或不是数字时返回 0 */
    private fun pageOf(pidCsv: String): Int {
        val parts = pidCsv.split(',')
        if (parts.size < 3) return 0
        return parts[2].trim().toIntOrNull() ?: 0
    }

    private fun expandReplyTo(raw: String, missing: MutableMap<Int, Int>?): String {
        val match = REPLY_HEAD.find(raw) ?: REPLY_HEAD_NO_BOLD.find(raw) ?: return raw
        val pidCsv = match.groupValues[1]
        val pid = pidCsv.substringBefore(',').toIntOrNull() ?: return raw
        val entry = lookup(pid)
        if (entry == null) {
            missing?.put(pid, pageOf(pidCsv))
            return raw
        }

        val uid = match.groupValues[2]
        val name = match.groupValues[3].trim()
        val date = match.groupValues[4].trim()
        val head = buildString {
            append("[quote][pid=").append(pidCsv).append("]Reply[/pid] ")
            append("[b]Post by [uid=").append(uid).append(']').append(name).append("[/uid] ")
            append('(').append(louAndDate(entry.lou, date)).append("):[/b]")
        }

        var rest = raw.substring(match.range.last + 1)
        // 原文在引用头后面可能本来就带 <br/>，先清掉，只由这里决定引用块和正文之间的间距
        rest = LEADING_BREAKS.replace(rest, "").trim()
        if (!match.value.contains("[/b]", ignoreCase = true) && rest.endsWith("[/b]")) {
            rest = rest.dropLast(4).trimEnd()
        }

        return if (rest.isEmpty()) {
            "$head<br/><br/>${entry.body}<br/>[/quote]"
        } else {
            "$head<br/><br/>${entry.body}<br/>[/quote]<br/><br/>$rest"
        }
    }

    private fun attachLou(raw: String, missing: MutableMap<Int, Int>?): String {
        return QUOTE_HEAD.replace(raw) { match ->
            val pidCsv = match.groupValues[1]
            val pid = pidCsv.substringBefore(',').toIntOrNull()
            val entry = if (pid != null) lookup(pid) else null
            if (entry == null || entry.lou <= 0) {
                // 标准引用块也拿不到被引用楼时，同样交给上层反查：
                // 补上了才能显示「第几楼」，补不上就维持只改名不写楼号
                if (pid != null) missing?.put(pid, pageOf(pidCsv))
                return@replace match.value
            }
            val date = match.groupValues[4].trim()
            // 已经带过楼号就不再叠一层
            if (date.contains("楼")) return@replace match.value
            val open = match.value.lastIndexOf('(')
            val close = match.value.lastIndexOf(')')
            if (open < 0 || close < open) return@replace match.value
            val tail = match.value.substring(close + 1)
            match.value.substring(0, open) + "(" + louAndDate(entry.lou, date) + ")" + tail
        }
    }

    private fun louAndDate(lou: Int, date: String): String {
        val d = date.trim()
        return when {
            lou <= 0 -> d
            d.isEmpty() -> "$lou 楼"
            else -> "$lou 楼, $d"
        }
    }

    /** 摘出「这一楼自己说的话」：去掉它自带的引用块与引用头，再截断 */
    private fun bodyOf(raw: String?): String {
        var s = raw?.trim().orEmpty()
        if (s.isEmpty()) return ""
        s = LEADING_QUOTE.replace(s, "")
        val match = REPLY_HEAD.find(s) ?: REPLY_HEAD_NO_BOLD.find(s)
        if (match != null) {
            s = s.substring(match.range.last + 1)
        }
        s = s.trim()
        if (s.endsWith("[/b]")) {
            s = s.dropLast(4).trimEnd()
        }
        if (s.startsWith("[b]") && s.endsWith("[/b]") && s.indexOf("[/b]") == s.length - 4) {
            s = s.substring(3, s.length - 4).trim()
        }
        return clip(s)
    }

    private fun clip(text: String): String {
        if (text.length <= BODY_LIMIT) return text
        var cut = text.substring(0, BODY_LIMIT)
        // 别把半个 ubb 标签或半个 html 标签截进来
        val bracket = cut.lastIndexOf('[')
        if (bracket >= 0 && cut.indexOf(']', bracket) < 0) cut = cut.substring(0, bracket)
        val lt = cut.lastIndexOf('<')
        if (lt >= 0 && cut.indexOf('>', lt) < 0) cut = cut.substring(0, lt)
        return cut.trimEnd() + "……"
    }

    private fun lookup(pid: Int): Entry? = synchronized(pool) { pool[pid] }

    /** 单测与排障用：把池清空，避免用例之间互相影响 */
    fun clearForTest() {
        synchronized(pool) { pool.clear() }
    }
}
