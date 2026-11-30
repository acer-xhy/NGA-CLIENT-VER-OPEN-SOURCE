package gov.anzong.androidnga.debug

/**
 * 原生正文渲染的模拟语料。
 *
 * 目标不是复刻某一个真实楼层，而是把 [com.client.androidnga.core.ast.NgaAstParser]
 * 可能产出的节点类型、常见组合、异常输入都各给一个可渲染样本。
 * 只存在于 debug 构建，不会进入 release 包。
 */
object NgaAstMockData {

    data class MockCase(
        val title: String,
        val raw: String,
        val signature: String? = null,
    )

    private val transparentPng = "file:///android_asset/ast_mock_image.png"

    val cases: List<MockCase> = listOf(
        MockCase(
            "01 纯文本 / 三种换行",
            "第一行\n第二行<br>第三行<br/>第四行<br />第五行"
        ),
        MockCase(
            "02 HTML 实体还原",
            "&amp; &lt; &gt; &nbsp; &#39; &amp;#160; &quot;"
        ),
        MockCase(
            "03 基础内联样式",
            "[b]粗体[/b] [i]斜体[/i] [u]下划线[/u] [del]删除线[/del] [b][i][u]叠加[/u][/i][/b]"
        ),
        MockCase(
            "04 颜色 / 字号",
            "[color=red]红色[/color] [color=#1677FF]十六进制蓝[/color] " +
                "[color=rgb(0,128,0)]RGB 绿[/color] [size=6]字号 6[/size] [size=150%]150%[/size]"
        ),
        MockCase(
            "05 对齐",
            "[align=left]左对齐[/align]\n[align=center]居中[/align]\n[align=right]右对齐[/align]"
        ),
        MockCase(
            "06 引用 / pid / uid",
            "[quote][pid=1,2,1]Reply[/pid] [b]Post by [uid=3]User[/uid] (2026-01-01):[/b]<br/>" +
                "引用正文第一行<br/>引用正文第二行[/quote]"
        ),
        MockCase(
            "07 嵌套引用",
            "[quote]外层[quote]内层[b]加粗[/b][/quote]回到外层[/quote]"
        ),
        MockCase(
            "08 表情 / 兼容无 s: 前缀",
            "[s:ac:哭笑] [s:ac:茶] [ac:哭] [s:ng:doge] [s:pst:开心] [s:ac:不存在]"
        ),
        MockCase(
            "09 提及 / 站内标识",
            "[@某人] [uid=123]用户[/uid] [tid=456]主题[/tid] [pid=789,456,1]楼层[/pid]"
        ),
        MockCase(
            "10 链接",
            "[url]https://example.com/plain[/url]\n" +
                "[url=https://example.com/a?b=1]带参数链接[/url]\n" +
                "[link=https://example.com/c]link 标签[/link]"
        ),
        MockCase(
            "11 图片",
            "[img]$transparentPng[/img]\n" +
                "[img]$transparentPng[/img]\n" +
                "[img]$transparentPng[/img]"
        ),
        MockCase(
            "12 媒体",
            "[flash=video]https://example.com/mock.mp4[/flash]\n" +
                "[video]https://example.com/mock2.mp4[/video]\n" +
                "[audio]https://example.com/mock.mp3[/audio]"
        ),
        MockCase(
            "13 折叠",
            "[collapse=展开标题]折叠内容 [b]加粗[/b] [s:ac:哭笑][/collapse]"
        ),
        MockCase(
            "14 列表 / 有序列表",
            "[list][*]第一项[/*][*]第二项[/*][/list]\n" +
                "[list=1][*]第一项[/*][*]第二项[/*][/list]"
        ),
        MockCase(
            "15 代码",
            "[code]val x = 1\nfun main() {\n    println(x)\n}[/code]"
        ),
        MockCase(
            "16 表格 / colspan / rowspan / td 宽度",
            "[table][tr][td1]A[/td1][td2 colspan=2]B[/td2][/tr]" +
                "[tr][td rowspan=2]C[/td][td]D[/td][td]E[/td][/tr]" +
                "[tr][td]F[/td][td]G[/td][/tr][/table]"
        ),
        MockCase(
            "17 骰子 / 分割线",
            "[dice]1d100[/dice] [dice]2d6+3[/dice]\n[hr]"
        ),
        MockCase(
            "18 未知标签：font / cnarmory",
            "[font=serif]未知字体仍保留文字[/font]\n" +
                "[cnarmory 风暴之鳞 含头三十公分]"
        ),
        MockCase(
            "19 未闭合 / 游离关闭标签",
            "[quote]未闭合引用 [b]粗体 [/i] 游离关闭 [/unknown]"
        ),
        MockCase(
            "20 深层嵌套 40 层 b",
            "[b]".repeat(40) + "深层文本" + "[/b]".repeat(40)
        ),
        MockCase(
            "21 长文本",
            (1..240).joinToString("") { "第${it}段" }
        ),
        MockCase(
            "22 签名",
            "正文带签名，开启签名开关时应在下方渲染。",
            "签名第一行<br/>[b]加粗签名[/b] [s:ac:茶]<br/>[collapse=签名折叠]签名折叠内容[/collapse]"
        ),
        MockCase(
            "23 混合内容",
            "[b]标题[/b]\n[quote]引用 [s:ac:goodjob][/quote]\n" +
                "[list][*]列表项[/*][/list]\n[table][tr][td]表格[/td][/tr][/table]\n" +
                "[url=https://example.com]链接[/url] [img]$transparentPng[/img]"
        ),
    )
}
