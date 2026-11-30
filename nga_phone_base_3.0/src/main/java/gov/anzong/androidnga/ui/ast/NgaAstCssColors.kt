package gov.anzong.androidnga.ui.ast

import androidx.compose.ui.graphics.Color
import kotlin.math.roundToInt

/**
 * WebView 侧颜色是直接拼进 CSS 交给浏览器解析的
 * （`ForumBasicDecoder` 里 `[color=xxx]` → `<span style='color:xxx'>`），
 * 所以浏览器认识的颜色这里都要认识，否则同一楼层在两种渲染下颜色不一致。
 *
 * 表里是 CSS Color Module Level 4 的全部命名色。
 * `android.graphics.Color.parseColor` 只认 `#rgb` / `#aarrggbb` / `rgb()` 这些写法，
 * 命名色完全解析不了，所以必须自带一张表。
 */
internal object NgaAstCssColors {

    private val NAMED: Map<String, Int> = HashMap<String, Int>(192).apply {
        put("aliceblue", 0xFFF0F8FF.toInt())
        put("antiquewhite", 0xFFFAEBD7.toInt())
        put("aqua", 0xFF00FFFF.toInt())
        put("aquamarine", 0xFF7FFFD4.toInt())
        put("azure", 0xFFF0FFFF.toInt())
        put("beige", 0xFFF5F5DC.toInt())
        put("bisque", 0xFFFFE4C4.toInt())
        put("black", 0xFF000000.toInt())
        put("blanchedalmond", 0xFFFFEBCD.toInt())
        put("blue", 0xFF0000FF.toInt())
        put("blueviolet", 0xFF8A2BE2.toInt())
        put("brown", 0xFFA52A2A.toInt())
        put("burlywood", 0xFFDEB887.toInt())
        put("cadetblue", 0xFF5F9EA0.toInt())
        put("chartreuse", 0xFF7FFF00.toInt())
        put("chocolate", 0xFFD2691E.toInt())
        put("coral", 0xFFFF7F50.toInt())
        put("cornflowerblue", 0xFF6495ED.toInt())
        put("cornsilk", 0xFFFFF8DC.toInt())
        put("crimson", 0xFFDC143C.toInt())
        put("cyan", 0xFF00FFFF.toInt())
        put("darkblue", 0xFF00008B.toInt())
        put("darkcyan", 0xFF008B8B.toInt())
        put("darkgoldenrod", 0xFFB8860B.toInt())
        put("darkgray", 0xFFA9A9A9.toInt())
        put("darkgreen", 0xFF006400.toInt())
        put("darkgrey", 0xFFA9A9A9.toInt())
        put("darkkhaki", 0xFFBDB76B.toInt())
        put("darkmagenta", 0xFF8B008B.toInt())
        put("darkolivegreen", 0xFF556B2F.toInt())
        put("darkorange", 0xFFFF8C00.toInt())
        put("darkorchid", 0xFF9932CC.toInt())
        put("darkred", 0xFF8B0000.toInt())
        put("darksalmon", 0xFFE9967A.toInt())
        put("darkseagreen", 0xFF8FBC8F.toInt())
        put("darkslateblue", 0xFF483D8B.toInt())
        put("darkslategray", 0xFF2F4F4F.toInt())
        put("darkslategrey", 0xFF2F4F4F.toInt())
        put("darkturquoise", 0xFF00CED1.toInt())
        put("darkviolet", 0xFF9400D3.toInt())
        put("deeppink", 0xFFFF1493.toInt())
        put("deepskyblue", 0xFF00BFFF.toInt())
        put("dimgray", 0xFF696969.toInt())
        put("dimgrey", 0xFF696969.toInt())
        put("dodgerblue", 0xFF1E90FF.toInt())
        put("firebrick", 0xFFB22222.toInt())
        put("floralwhite", 0xFFFFFAF0.toInt())
        put("forestgreen", 0xFF228B22.toInt())
        put("fuchsia", 0xFFFF00FF.toInt())
        put("gainsboro", 0xFFDCDCDC.toInt())
        put("ghostwhite", 0xFFF8F8FF.toInt())
        put("gold", 0xFFFFD700.toInt())
        put("goldenrod", 0xFFDAA520.toInt())
        put("gray", 0xFF808080.toInt())
        put("green", 0xFF008000.toInt())
        put("greenyellow", 0xFFADFF2F.toInt())
        put("grey", 0xFF808080.toInt())
        put("honeydew", 0xFFF0FFF0.toInt())
        put("hotpink", 0xFFFF69B4.toInt())
        put("indianred", 0xFFCD5C5C.toInt())
        put("indigo", 0xFF4B0082.toInt())
        put("ivory", 0xFFFFFFF0.toInt())
        put("khaki", 0xFFF0E68C.toInt())
        put("lavender", 0xFFE6E6FA.toInt())
        put("lavenderblush", 0xFFFFF0F5.toInt())
        put("lawngreen", 0xFF7CFC00.toInt())
        put("lemonchiffon", 0xFFFFFACD.toInt())
        put("lightblue", 0xFFADD8E6.toInt())
        put("lightcoral", 0xFFF08080.toInt())
        put("lightcyan", 0xFFE0FFFF.toInt())
        put("lightgoldenrodyellow", 0xFFFAFAD2.toInt())
        put("lightgray", 0xFFD3D3D3.toInt())
        put("lightgreen", 0xFF90EE90.toInt())
        put("lightgrey", 0xFFD3D3D3.toInt())
        put("lightpink", 0xFFFFB6C1.toInt())
        put("lightsalmon", 0xFFFFA07A.toInt())
        put("lightseagreen", 0xFF20B2AA.toInt())
        put("lightskyblue", 0xFF87CEFA.toInt())
        put("lightslategray", 0xFF778899.toInt())
        put("lightslategrey", 0xFF778899.toInt())
        put("lightsteelblue", 0xFFB0C4DE.toInt())
        put("lightyellow", 0xFFFFFFE0.toInt())
        put("lime", 0xFF00FF00.toInt())
        put("limegreen", 0xFF32CD32.toInt())
        put("linen", 0xFFFAF0E6.toInt())
        put("magenta", 0xFFFF00FF.toInt())
        put("maroon", 0xFF800000.toInt())
        put("mediumaquamarine", 0xFF66CDAA.toInt())
        put("mediumblue", 0xFF0000CD.toInt())
        put("mediumorchid", 0xFFBA55D3.toInt())
        put("mediumpurple", 0xFF9370DB.toInt())
        put("mediumseagreen", 0xFF3CB371.toInt())
        put("mediumslateblue", 0xFF7B68EE.toInt())
        put("mediumspringgreen", 0xFF00FA9A.toInt())
        put("mediumturquoise", 0xFF48D1CC.toInt())
        put("mediumvioletred", 0xFFC71585.toInt())
        put("midnightblue", 0xFF191970.toInt())
        put("mintcream", 0xFFF5FFFA.toInt())
        put("mistyrose", 0xFFFFE4E1.toInt())
        put("moccasin", 0xFFFFE4B5.toInt())
        put("navajowhite", 0xFFFFDEAD.toInt())
        put("navy", 0xFF000080.toInt())
        put("oldlace", 0xFFFDF5E6.toInt())
        put("olive", 0xFF808000.toInt())
        put("olivedrab", 0xFF6B8E23.toInt())
        put("orange", 0xFFFFA500.toInt())
        put("orangered", 0xFFFF4500.toInt())
        put("orchid", 0xFFDA70D6.toInt())
        put("palegoldenrod", 0xFFEEE8AA.toInt())
        put("palegreen", 0xFF98FB98.toInt())
        put("paleturquoise", 0xFFAFEEEE.toInt())
        put("palevioletred", 0xFFDB7093.toInt())
        put("papayawhip", 0xFFFFEFD5.toInt())
        put("peachpuff", 0xFFFFDAB9.toInt())
        put("peru", 0xFFCD853F.toInt())
        put("pink", 0xFFFFC0CB.toInt())
        put("plum", 0xFFDDA0DD.toInt())
        put("powderblue", 0xFFB0E0E6.toInt())
        put("purple", 0xFF800080.toInt())
        put("rebeccapurple", 0xFF663399.toInt())
        put("red", 0xFFFF0000.toInt())
        put("rosybrown", 0xFFBC8F8F.toInt())
        put("royalblue", 0xFF4169E1.toInt())
        put("saddlebrown", 0xFF8B4513.toInt())
        put("salmon", 0xFFFA8072.toInt())
        put("sandybrown", 0xFFF4A460.toInt())
        put("seagreen", 0xFF2E8B57.toInt())
        put("seashell", 0xFFFFF5EE.toInt())
        put("sienna", 0xFFA0522D.toInt())
        put("silver", 0xFFC0C0C0.toInt())
        put("skyblue", 0xFF87CEEB.toInt())
        put("slateblue", 0xFF6A5ACD.toInt())
        put("slategray", 0xFF708090.toInt())
        put("slategrey", 0xFF708090.toInt())
        put("snow", 0xFFFFFAFA.toInt())
        put("springgreen", 0xFF00FF7F.toInt())
        put("steelblue", 0xFF4682B4.toInt())
        put("tan", 0xFFD2B48C.toInt())
        put("teal", 0xFF008080.toInt())
        put("thistle", 0xFFD8BFD8.toInt())
        put("tomato", 0xFFFF6347.toInt())
        put("turquoise", 0xFF40E0D0.toInt())
        put("violet", 0xFFEE82EE.toInt())
        put("wheat", 0xFFF5DEB3.toInt())
        put("white", 0xFFFFFFFF.toInt())
        put("whitesmoke", 0xFFF5F5F5.toInt())
        put("yellow", 0xFFFFFF00.toInt())
        put("yellowgreen", 0xFF9ACD32.toInt())
    }

    /** 完整命名色表，供单测和样张核对用 */
    val namedColors: Map<String, Int> get() = NAMED

    /**
     * 解析 `[color=xxx]` 里的取值。支持命名色、`#rgb` / `#rgba` / `#rrggbb` / `#rrggbbaa`、
     * `rgb()` / `rgba()`。无法识别的返回 null，由调用方保持原色。
     *
     * 这里没有用 `android.graphics.Color.parseColor`，两个原因：
     * 1. 它把 4 位 / 8 位色值当 ARGB 解析，而 CSS 是 RGB 在前、alpha 在后，语义正好相反；
     * 2. 它是 Android 框架类，纯 JVM 单测里调不到。
     */
    fun parse(raw: String?): Color? {
        val value = raw?.trim()?.removePrefix("=")?.trim()?.takeIf { it.isNotEmpty() } ?: return null

        NAMED[value.lowercase()]?.let { return Color(it) }
        if (value.equals("transparent", ignoreCase = true)) return Color.Transparent

        parseHex(value)?.let { return Color(it) }
        parseRgbFunction(value)?.let { return Color(it) }
        return null
    }

    private fun hexDigit(char: Char): Int? = when (char) {
        in '0'..'9' -> char - '0'
        in 'a'..'f' -> char - 'a' + 10
        in 'A'..'F' -> char - 'A' + 10
        else -> null
    }

    private fun parseHex(value: String): Int? {
        if (!value.startsWith("#")) return null
        val hex = value.substring(1)
        if (hex.length !in intArrayOf(3, 4, 6, 8)) return null
        val digits = IntArray(hex.length) { hexDigit(hex[it]) ?: return null }
        fun expand(index: Int): Int = digits[index] * 17
        fun pair(index: Int): Int = digits[index] * 16 + digits[index + 1]

        return when (digits.size) {
            // #rgb
            3 -> opaque(expand(0), expand(1), expand(2))
            // #rgba
            4 -> argb(expand(3), expand(0), expand(1), expand(2))
            // #rrggbb
            6 -> opaque(pair(0), pair(2), pair(4))
            // #rrggbbaa
            8 -> argb(pair(6), pair(0), pair(2), pair(4))
            else -> null
        }
    }

    private val RGB_FUNCTION = Regex(
        "rgba?\\(\\s*([0-9.]+%?)\\s*,\\s*([0-9.]+%?)\\s*,\\s*([0-9.]+%?)\\s*(?:,\\s*([0-9.]+%?)\\s*)?\\)",
        RegexOption.IGNORE_CASE
    )

    private fun parseRgbFunction(value: String): Int? {
        val match = RGB_FUNCTION.matchEntire(value.trim()) ?: return null
        val red = colorChannel(match.groupValues[1]) ?: return null
        val green = colorChannel(match.groupValues[2]) ?: return null
        val blue = colorChannel(match.groupValues[3]) ?: return null
        val alpha = alphaChannel(match.groupValues[4].takeIf { it.isNotEmpty() })
        return argb(alpha, red, green, blue)
    }

    private fun colorChannel(raw: String): Int? {
        val number = if (raw.endsWith("%")) {
            (raw.dropLast(1).toFloatOrNull() ?: return null) * 255f / 100f
        } else {
            raw.toFloatOrNull() ?: return null
        }
        return number.roundToInt().coerceIn(0, 255)
    }

    private fun alphaChannel(raw: String?): Int {
        if (raw == null) return 255
        val number = if (raw.endsWith("%")) {
            (raw.dropLast(1).toFloatOrNull() ?: return 255) * 255f / 100f
        } else {
            (raw.toFloatOrNull() ?: return 255) * 255f
        }
        return number.roundToInt().coerceIn(0, 255)
    }

    private fun opaque(red: Int, green: Int, blue: Int): Int =
        argb(255, red, green, blue)

    private fun argb(alpha: Int, red: Int, green: Int, blue: Int): Int =
        (alpha shl 24) or (red shl 16) or (green shl 8) or blue
}
