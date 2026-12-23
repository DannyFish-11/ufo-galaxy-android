package com.wangzan101.mika.core.agent

import com.wangzan101.mika.core.model.Part
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 引用前面的消息:写进话里给模型的样子、截断、拆回来,旧的话照原样;存下的轮次带着引用。 */
class QuoteMessageTest {
    private val mika = QuoteMessage.Quote(QuoteMessage.From.Mika, "明天上午有小雨\n下午转晴")

    @Test fun theModelSeesWhoIsQuotedAndWhat() {
        assertEquals(
            "> [Quoting your earlier reply]\n> 明天上午有小雨\n> 下午转晴\n\n那要带伞吗",
            QuoteMessage.compose(mika, "那要带伞吗"),
        )
        assertEquals(
            "> [Quoting my earlier message]\n> 帮我查明天的天气\n\n换成后天",
            QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.You, "帮我查明天的天气"), "换成后天"),
        )
        // 引的内容里的空行写成单独一个「>」,整块仍连在一起
        assertEquals(
            "> [Quoting your earlier reply]\n> 第一段\n>\n> 第二段\n\n继续",
            QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.Mika, "第一段\n\n第二段"), "继续"),
        )
    }

    @Test fun noQuoteLeavesTheWordsAlone() {
        assertEquals("查天气", QuoteMessage.compose(null, "查天气"))
        assertEquals("查天气", QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.Mika, "  "), "查天气"))
    }

    @Test fun longQuotesAreClipped() {
        val long = "字".repeat(QuoteMessage.MAX_CHARS + 50)
        val clipped = QuoteMessage.clip(long)
        assertEquals(QuoteMessage.MAX_CHARS + 1, clipped.length)
        assertTrue(clipped.endsWith("…"))
        assertEquals("短的", QuoteMessage.clip("  短的 \n"))
        val sent = QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.Mika, long), "这段太长了")
        assertEquals(clipped, QuoteMessage.parse(sent).quote?.text)
    }

    /** 引用按单元截到 MAX_CHARS:切点落在 emoji 中间时退一格,不以半个代理结尾;emoji 整个在上限之内的照旧。 */
    @Test fun aQuoteIsNotCutInsideAnEmoji() {
        val long = "字".repeat(QuoteMessage.MAX_CHARS - 1) + "🎉后面还有"
        assertEquals("字".repeat(QuoteMessage.MAX_CHARS - 1) + "…", QuoteMessage.clip(long))
        val fits = "字".repeat(QuoteMessage.MAX_CHARS - 2) + "🎉"
        assertEquals(fits, QuoteMessage.clip(fits))
    }

    @Test fun parsesBackWhatWasComposed() {
        val p = QuoteMessage.parse(QuoteMessage.compose(mika, "那要带伞吗"))
        assertEquals(mika, p.quote)
        assertEquals("那要带伞吗", p.words)
        val blank = QuoteMessage.parse(QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.You, "a\n\nb"), "c"))
        assertEquals("a\n\nb", blank.quote?.text)
        assertEquals("c", blank.words)
    }

    // 旧对话里的话没有引用那一行:原样显示;以「>」开头的普通话也不当成引用
    @Test fun oldMessagesHaveNoQuote() {
        assertNull(QuoteMessage.parse("查天气").quote)
        assertEquals("查天气", QuoteMessage.parse("查天气").words)
        assertNull(QuoteMessage.parse("> 这句是我自己写的\n后面").quote)
        assertEquals("> 这句是我自己写的\n后面", QuoteMessage.words("> 这句是我自己写的\n后面"))
    }

    // 存下的轮次原样带着引用;给模型的上文里也看得出引的是什么
    @Test fun storedTurnsKeepTheQuote() {
        val goal = QuoteMessage.compose(mika, "那要带伞吗")
        val context = (Conversation.context(listOf(Turn(goal, "要带", "succeeded")))!!.parts.single() as Part.Text).text
        assertTrue(context.contains("[Quoting your earlier reply]"))
        assertTrue(context.contains("明天上午有小雨"))
    }

    // ---- 多段引用并批注 ----

    // 单条、没有批注时,走旧格式,和旧 compose 逐字节一致
    @Test fun singleUnannotatedQuoteKeepsTheOldFormat() {
        val q = QuoteMessage.Quotes(
            QuoteMessage.From.Mika,
            listOf(QuoteMessage.AnnotatedQuote("明天上午有小雨\n下午转晴")),
        )
        assertEquals(
            "> [Quoting your earlier reply]\n> 明天上午有小雨\n> 下午转晴\n\n那要带伞吗",
            QuoteMessage.compose(q, "那要带伞吗"),
        )
    }

    @Test fun multipleQuotesWithNotesRoundTrip() {
        val q = QuoteMessage.Quotes(
            QuoteMessage.From.Mika,
            listOf(
                QuoteMessage.AnnotatedQuote("明天上午有小雨", "这里的明天指哪天？"),
                QuoteMessage.AnnotatedQuote("建议带伞，午后转晴"),
            ),
        )
        val sent = QuoteMessage.compose(q, "那要带伞吗")
        assertEquals(
            "> [Quoting your earlier reply]\n> 1. 明天上午有小雨\n>批注：这里的明天指哪天？\n> 2. 建议带伞，午后转晴\n\n那要带伞吗",
            sent,
        )
        val p = QuoteMessage.parseQuotes(sent)
        assertEquals(q, p.quotes)
        assertEquals("那要带伞吗", p.words)
    }

    // 没有批注就不输出「批注：」行
    @Test fun emptyNotesProduceNoNoteLine() {
        val q = QuoteMessage.Quotes(
            QuoteMessage.From.Mika,
            listOf(
                QuoteMessage.AnnotatedQuote("第一段"),
                QuoteMessage.AnnotatedQuote("第二段"),
            ),
        )
        val sent = QuoteMessage.compose(q, "")
        assertEquals(
            "> [Quoting your earlier reply]\n> 1. 第一段\n> 2. 第二段",
            sent,
        )
        assertFalse(sent.contains("批注"))
        assertEquals(q, QuoteMessage.parseQuotes(sent).quotes)
    }

    // 多行引文、引文首行以「1. 」开头都不会和条目序号串行
    @Test fun multiLinePassageAndLeadingNumberSurvive() {
        val q = QuoteMessage.Quotes(
            QuoteMessage.From.Mika,
            listOf(QuoteMessage.AnnotatedQuote("1. 首先\n2. 其次", "展开讲讲")),
        )
        val sent = QuoteMessage.compose(q, "继续")
        assertEquals(
            "> [Quoting your earlier reply]\n> 1. 1. 首先\n>    2. 其次\n>批注：展开讲讲\n\n继续",
            sent,
        )
        assertEquals(q, QuoteMessage.parseQuotes(sent).quotes)
    }

    // 引文总量累计截断:第一条用满,第二条按剩余额度截
    @Test fun cumulativeQuoteTextIsClipped() {
        val long = "字".repeat(600)
        val q = QuoteMessage.Quotes(
            QuoteMessage.From.Mika,
            listOf(
                QuoteMessage.AnnotatedQuote(long),
                QuoteMessage.AnnotatedQuote(long),
            ),
        )
        val p = QuoteMessage.parseQuotes(QuoteMessage.compose(q, "话"))
        val items = p.quotes!!.items
        assertEquals(2, items.size)
        assertEquals(600, items[0].text.length)
        assertEquals(QuoteMessage.MAX_CHARS - 600 + 1, items[1].text.length)
    }

    // 旧单条格式也能被 parseQuotes 读回来:等价于一条无批注引用
    @Test fun parsesOldSingleFormatAsOneUnannotatedQuote() {
        val p = QuoteMessage.parseQuotes("> [Quoting your earlier reply]\n> 明天上午有小雨\n\n那要带伞吗")
        assertEquals(
            QuoteMessage.Quotes(
                QuoteMessage.From.Mika,
                listOf(QuoteMessage.AnnotatedQuote("明天上午有小雨", "")),
            ),
            p.quotes,
        )
        assertEquals("那要带伞吗", p.words)
    }

    // 取舍:旧单条引用若内容本身就是编号列表,和新的多段编号格式逐字节相同,只能按多段读——序号当条目序号、列表文字保留。
    // 钉住这个行为,提醒「旧编号列表引文」会失去原来的序号标记。
    @Test fun oldNumberedListQuoteIsReadAsMultipleItems() {
        val p = QuoteMessage.parseQuotes("> [Quoting your earlier reply]\n> 1. 首先\n> 2. 其次\n\n话")
        assertEquals(
            QuoteMessage.Quotes(
                QuoteMessage.From.Mika,
                listOf(QuoteMessage.AnnotatedQuote("首先"), QuoteMessage.AnnotatedQuote("其次")),
            ),
            p.quotes,
        )
        assertEquals("话", p.words)
    }

    @Test fun ambiguousPassagesRemainOneQuoteAndNeverBecomeUserWords() {
        val passages = listOf(
            "1. 第一项\n普通续行\n2. 第二项",
            "批注：这是原文",
            "4. 第四项\n5. 第五项",
            "1. 第一项\n3. 第三项",
            "1. 第一项\n1. 又一项",
            "1. 示例\n   批注：第一行\n   批注：第二行",
            "1. 示例\n   批注：原文\n   后面还有一行",
        )
        for (passage in passages) {
            val raw = QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.Mika, passage), "继续")
            val parsed = QuoteMessage.parseQuotes(raw)
            assertEquals(passage, "继续", parsed.words)
            assertEquals(passage, listOf(QuoteMessage.AnnotatedQuote(passage)), parsed.quotes?.items)
            assertEquals(raw, QuoteMessage.compose(parsed.quotes!!, parsed.words))
        }
    }

    @Test fun numberedLinesInUserWordsDoNotChangeTheQuote() {
        val body = "> 2. 这是我的问题\n> 3. 还有一个问题"
        val raw = QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.Mika, "1. 这是原文"), body)
        val parsed = QuoteMessage.parseQuotes(raw)
        assertEquals("1. 这是原文", parsed.quotes?.items?.single()?.text)
        assertEquals(body, parsed.words)
    }

    @Test fun parseQuotesWithoutQuoteReturnsNull() {
        val p = QuoteMessage.parseQuotes("查天气")
        assertNull(p.quotes)
        assertEquals("查天气", p.words)
    }
}
