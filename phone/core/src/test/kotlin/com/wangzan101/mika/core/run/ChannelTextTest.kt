package com.wangzan101.mika.core.run

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelTextTest {

    @Test fun splitPrefersParagraphThenSentenceAndStaysWithinLimit() {
        val p1 = "a".repeat(120)
        val p2 = "b".repeat(120)
        assertEquals(listOf(p1, p2), ChannelText.split("$p1\n\n$p2", maxLen = 200))

        // 没有换行时切在句末标点后,而不是硬切在句子中间。
        val text = "第一句话说完了。".repeat(20) + "最后一句"
        val chunks = ChannelText.split(text, maxLen = 50)
        assertTrue(chunks.all { it.length <= 50 })
        assertTrue(chunks.dropLast(1).all { it.endsWith("。") })
        assertEquals(text, chunks.joinToString(""))

        val english = "This is one sentence. ".repeat(10).trim()
        assertTrue(ChannelText.split(english, maxLen = 60).dropLast(1).all { it.endsWith(".") })
    }

    @Test fun hardCutKeepsSurrogatePairTogether() {
        val text = "中".repeat(1999) + "😀" + "文"
        assertEquals(listOf("中".repeat(1999), "😀文"), ChannelText.split(text, maxLen = 2000))
        assertEquals(emptyList<String>(), ChannelText.split("  ", maxLen = 2000))
    }

    /** 在换行处切开时,下一条开头那一行的缩进(代码、堆栈)留着;中间的空行照旧去掉。 */
    @Test fun splitAtLineBreakKeepsNextLineIndent() {
        assertEquals(listOf("x".repeat(40), "    y = 1"), ChannelText.split("x".repeat(40) + "\n    y = 1", maxLen = 45))
        assertEquals(listOf("x".repeat(40), "  y = 1"), ChannelText.split("x".repeat(40) + "\n\n  \n  y = 1", maxLen = 45))
        // 在空格处切开时(没有换行),下一条开头的空格照旧去掉
        assertEquals(listOf("a".repeat(40), "b".repeat(10)), ChannelText.split("a".repeat(40) + "   " + "b".repeat(10), maxLen = 45))
    }

    /** 只有纯文本渠道保留缩进;Markdown 渠道切口不补围栏,行首缩进可能被当成格式,照旧去掉。 */
    @Test fun prepareKeepsIndentOnlyForPlainText() {
        val text = "x".repeat(40) + "\n    y = 1"
        assertEquals(listOf("x".repeat(40), "    y = 1"), ChannelText.prepare(text, ChannelMarkup.Plain, 45))
        assertEquals(listOf("x".repeat(40), "y = 1"), ChannelText.prepare(text, ChannelMarkup.Markdown, 45))
        assertEquals(listOf("x".repeat(40), "y = 1"), ChannelText.prepare(text, ChannelMarkup.SlackMrkdwn, 45))
    }

    @Test fun markdownIsConvertedPerChannel() {
        val md = "## 标题\n**粗体** 和 *斜体*,~~删掉~~,见 [文档](https://x.dev/a?b=1&c=2)\n- 第一项\n> 引用\n`a*b*c`\n```kotlin\nval x = 1 < 2\n```"

        assertEquals(md, ChannelText.format(md, ChannelMarkup.Markdown))

        assertEquals(
            "*标题*\n*粗体* 和 _斜体_,~删掉~,见 <https://x.dev/a?b=1&amp;c=2|文档>\n• 第一项\n> 引用\n`a*b*c`\n```val x = 1 &lt; 2```",
            ChannelText.format(md, ChannelMarkup.SlackMrkdwn),
        )

        assertEquals(
            "标题\n粗体 和 斜体,删掉,见 文档 (https://x.dev/a?b=1&c=2)\n• 第一项\n引用\na*b*c\nval x = 1 < 2",
            ChannelText.format(md, ChannelMarkup.Plain),
        )
    }

    @Test fun snakeCaseAndBareAsterisksAreLeftAlone() {
        val text = "run my_tool_name with 2 * 3 * 4"
        assertEquals(text, ChannelText.format(text, ChannelMarkup.Plain))
        assertEquals(text, ChannelText.format(text, ChannelMarkup.SlackMrkdwn))
    }

    /** 行内成对的三反引号是行内代码,不是代码块围栏;里面的字不能被当成语言标记丢掉。 */
    @Test fun inlineTripleBackticksKeepTheirContent() {
        val mid = "先运行 ```npm install``` 再刷新"
        assertEquals("先运行 npm install 再刷新", ChannelText.format(mid, ChannelMarkup.Plain))
        assertEquals("先运行 `npm install` 再刷新", ChannelText.format(mid, ChannelMarkup.SlackMrkdwn))
        assertEquals(mid, ChannelText.format(mid, ChannelMarkup.Markdown))

        val lead = "```npm test``` 是测试命令"
        assertEquals("npm test 是测试命令", ChannelText.format(lead, ChannelMarkup.Plain))
        assertEquals("`npm test` 是测试命令", ChannelText.format(lead, ChannelMarkup.SlackMrkdwn))

        val withStars = "run ```a*b*c``` and ```1 < 2```"
        assertEquals("run a*b*c and 1 < 2", ChannelText.format(withStars, ChannelMarkup.Plain))
        assertEquals("run `a*b*c` and `1 &lt; 2`", ChannelText.format(withStars, ChannelMarkup.SlackMrkdwn))

        // CommonMark 里用三反引号包带单反引号的代码
        val nested = "write ```a`b``` here"
        assertEquals("write a`b here", ChannelText.format(nested, ChannelMarkup.Plain))
    }

    /** 行内没配对的三反引号不是围栏,后面的文字照原样发出。 */
    @Test fun unpairedInlineTripleBackticksDoNotSwallowText() {
        val text = "用 ``` 表示代码\n下一段"
        assertEquals(text, ChannelText.format(text, ChannelMarkup.Plain))
        assertEquals(text, ChannelText.format(text, ChannelMarkup.SlackMrkdwn))
    }

    /** 行首的代码块照旧:去语言标记、内容原样保留,前后段落不粘连,块内行中的 ``` 不提前收尾。 */
    @Test fun fencedCodeBlockFollowedByParagraphStillWorks() {
        val md = "上一段\n```kotlin\nval x = 1\n```\n下一段"
        assertEquals("上一段\nval x = 1\n下一段", ChannelText.format(md, ChannelMarkup.Plain))
        assertEquals("上一段\n```val x = 1```\n下一段", ChannelText.format(md, ChannelMarkup.SlackMrkdwn))

        val inside = "```markdown\nuse ```x``` here\n```"
        assertEquals("use ```x``` here", ChannelText.format(inside, ChannelMarkup.Plain))
    }
}
