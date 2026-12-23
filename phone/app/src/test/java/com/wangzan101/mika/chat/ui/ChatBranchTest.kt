package com.wangzan101.mika.chat.ui

import com.wangzan101.mika.core.agent.AttachedPage
import com.wangzan101.mika.core.agent.QuoteMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.wangzan101.mika.settings.ui.models.Page

/** 长按哪一条消息能分支:只有已答完的回答,且这个对话没有任务在跑。 */
class ChatBranchTest {
    private fun exchange(status: ExchangeStatus) = Exchange("问", emptyList(), status, live = false)

    @Test fun onlyFinishedAnswersWithTextAreReadableEvenWhileAnotherTurnRuns() {
        val answer = exchange(ExchangeStatus.Done("答", null))
        val rows = listOf(answer, answer.copy(deskReply = "答"), exchange(ExchangeStatus.Working),
            exchange(ExchangeStatus.Done("  ", null)), exchange(ExchangeStatus.Failed("失败")), exchange(ExchangeStatus.Cancelled()))
        assertTrue(readableReply(rows, "r0"))
        assertTrue(readableReply(rows, "r1"))
        for (key in listOf("u0", "m0-a", "r2", "r3", "r4", "r5", "r6")) assertFalse(readableReply(rows, key))
    }

    @Test fun aFinishedAnswerCanBranch() {
        val exchanges = listOf(exchange(ExchangeStatus.Done("答", null)), exchange(ExchangeStatus.Working))
        assertEquals(0, branchableTurn(exchanges, "r0", blocked = false))
    }

    @Test fun failedAndCancelledTurnsCanBranch() {
        assertEquals(0, branchableTurn(listOf(exchange(ExchangeStatus.Failed("出错"))), "r0", blocked = false))
        assertEquals(0, branchableTurn(listOf(exchange(ExchangeStatus.Cancelled())), "r0", blocked = false))
    }

    @Test fun userMessagesSteersAndStatusCardsCannotBranch() {
        val exchanges = listOf(exchange(ExchangeStatus.Done("答", null)))
        assertNull(branchableTurn(exchanges, "u0", blocked = false))
        assertNull(branchableTurn(exchanges, "m0-steer", blocked = false))
        assertNull(branchableTurn(exchanges, "selectable-answer", blocked = false))
        assertNull(branchableTurn(exchanges, "r", blocked = false))
        assertNull(branchableTurn(exchanges, "r9", blocked = false))
    }

    @Test fun unfinishedTurnsCannotBranch() {
        assertNull(branchableTurn(listOf(exchange(ExchangeStatus.Working)), "r0", blocked = false))
        assertNull(branchableTurn(listOf(exchange(ExchangeStatus.WaitingUnlock)), "r0", blocked = false))
        assertNull(branchableTurn(listOf(exchange(ExchangeStatus.Queued("排队"))), "r0", blocked = false))
        assertNull(branchableTurn(listOf(exchange(ExchangeStatus.NeedsInput("问", null))), "r0", blocked = false))
        assertNull(branchableTurn(listOf(exchange(ExchangeStatus.Paused("稍等"))), "r0", blocked = false))
        assertNull(branchableTurn(listOf(exchange(ExchangeStatus.NeedsTakeover("付款", "请接管"))), "r0", blocked = false))
    }

    @Test fun aConversationWithARunningTaskCannotBranch() {
        val exchanges = listOf(exchange(ExchangeStatus.Done("答", null)))
        assertNull(branchableTurn(exchanges, "r0", blocked = true))
    }

    @Test fun onlyUserMessagesCanRetry() {
        val exchanges = listOf(exchange(ExchangeStatus.Done("答", null)))
        assertEquals(0, retryableTurn(exchanges, "u0", blocked = false))
        assertNull(retryableTurn(exchanges, "r0", blocked = false))
        assertNull(retryableTurn(exchanges, "m0-steer", blocked = false))
        assertNull(retryableTurn(exchanges, "u1", blocked = false))
        assertNull(retryableTurn(exchanges, "u", blocked = false))
        assertNull(retryableTurn(exchanges, "u0", blocked = true))
        assertNull(retryableTurn(listOf(exchange(ExchangeStatus.Done("答", null)).copy(goal = " ")), "u0", blocked = false))
    }

    /** 这一轮还没结束时用户的话也不能重新问:菜单不显示,和点了之后的判断一致。 */
    @Test fun unfinishedTurnsCannotRetry() {
        listOf(
            ExchangeStatus.Working, ExchangeStatus.WaitingUnlock, ExchangeStatus.Queued("排队"),
            ExchangeStatus.NeedsInput("问", null), ExchangeStatus.Paused("稍等"), ExchangeStatus.NeedsTakeover("付款", "请接管"),
        ).forEach { status ->
            val exchanges = listOf(exchange(status))
            assertNull(retryableTurn(exchanges, "u0", blocked = false))
            assertFalse(canRetryAt(exchanges, 0, blocked = false))
        }
        assertEquals(0, retryableTurn(listOf(exchange(ExchangeStatus.Failed("出错"))), "u0", blocked = false))
        assertEquals(0, retryableTurn(listOf(exchange(ExchangeStatus.Cancelled())), "u0", blocked = false))
    }

    /** 菜单用的键判断和动作用的轮次判断是同一个:能显示就能做,不能做就不显示。 */
    @Test fun menuAndActionAgree() {
        val statuses = listOf(ExchangeStatus.Done("答", null), ExchangeStatus.Working, ExchangeStatus.Queued("排队"), ExchangeStatus.Cancelled())
        for (status in statuses) for (blocked in listOf(true, false)) for (goal in listOf("问", " ")) {
            val exchanges = listOf(exchange(status).copy(goal = goal))
            assertEquals(canBranchAt(exchanges, 0, blocked), branchableTurn(exchanges, "r0", blocked) != null)
            assertEquals(canRetryAt(exchanges, 0, blocked), retryableTurn(exchanges, "u0", blocked) != null)
        }
    }

    @Test fun retryTextKeepsOnlyWhatTheUserWrote() {
        assertEquals("帮我改一下", retryText("帮我改一下"))
        assertEquals(
            "帮我改一下",
            retryText("> [Quoting your earlier reply]\n> 之前的话\n\n帮我改一下"),
        )
        assertEquals("", retryText("附件:/workspace/inbox/a.pdf(1 KB)"))
        assertEquals("", retryText("[[screen:s1]]"))
        val page = AttachedPage.compose(AttachedPage.Page("https://a.example/", "页", "选中的字"), "帮我改一下")
        assertEquals("帮我改一下", retryText(page))
        // 小应用页面派的活：重新问时输入框里是原字，值前后那对看不见的标记不带进去（不然删字时要多按一下）
        assertEquals("查 牛奶", retryText("查 " + com.wangzan101.mika.core.miniapp.PageValues.mark("牛奶")))
        assertFalse(needsReattach(page))
        assertTrue(needsReattach("[[screen:s1]]\n帮我看看"))
        assertTrue(needsReattach("看这个\n附件:/workspace/inbox/a.pdf(1 KB)"))
        assertFalse(needsReattach("只是文字"))
    }

    @Test fun editableMessagePartsKeepEachPassageAndNote() {
        val first = QuoteMessage.AnnotatedQuote("明天有小雨", "哪一天？")
        val second = QuoteMessage.AnnotatedQuote("建议带伞", "为什么？")
        val quotes = QuoteMessage.Quotes(QuoteMessage.From.Mika, listOf(first, second))
        val parts = EditableMessageParts.parse(QuoteMessage.compose(quotes, "继续"))
        assertEquals(quotes, parts.quote)
        assertEquals("继续", parts.words)
    }

    @Test fun editingOnlyTheBodyKeepsAmbiguousQuoteLinesOutOfUserWords() {
        for (passage in listOf("1. 甲\n说明\n2. 乙", "4. 甲\n5. 乙", "1. 甲\n   批注：乙\n   批注：丙")) {
            val quote = QuoteMessage.Quote(QuoteMessage.From.Mika, passage)
            val raw = QuoteMessage.compose(quote, "继续")
            val parts = EditableMessageParts.parse(raw)
            assertEquals("继续", parts.words)
            assertEquals(raw, parts.withoutFiles())
            assertEquals(QuoteMessage.compose(quote, "重试"), parts.compose("重试", parts.quote))
        }
    }

    @Test fun removingAttachmentLinesDoesNotClipNotesAtTheQuoteLimit() {
        val quotes = QuoteMessage.Quotes(QuoteMessage.From.You, listOf(
            QuoteMessage.AnnotatedQuote("甲".repeat(QuoteMessage.MAX_CHARS / 2), "前半段"),
            QuoteMessage.AnnotatedQuote("乙".repeat(QuoteMessage.MAX_CHARS / 2), "后半段"),
        ))
        val attached = com.wangzan101.mika.core.agent.AttachmentLines.compose(
            "继续", listOf("/workspace/inbox/a.pdf" to "2 KB"),
        )
        val parts = EditableMessageParts.parse(QuoteMessage.compose(quotes, attached))
        assertEquals(QuoteMessage.compose(quotes, "继续"), parts.withoutFiles())
    }

    @Test fun editableMessagePartsRoundTripsMetadataWhenEditingWordsAndQuote() {
        val page = AttachedPage.Page("https://example.com/doc", "Docs", "selected")
        val quote = QuoteMessage.Quote(QuoteMessage.From.Mika, "earlier answer")
        val quotes = QuoteMessage.Quotes(quote.from, listOf(QuoteMessage.AnnotatedQuote(quote.text)))
        val inner = com.wangzan101.mika.core.agent.AttachmentLines.compose(
            com.wangzan101.mika.core.screen.user.UserScreenMessage.compose("s1", "old question"),
            listOf("/workspace/inbox/a.pdf" to "2 KB"),
        )
        val raw = AttachedPage.compose(page, QuoteMessage.compose(quote, inner))

        val parts = EditableMessageParts.parse(raw)
        assertEquals(page, parts.page)
        assertEquals(quotes, parts.quote)
        assertEquals(listOf("/workspace/inbox/a.pdf" to "2 KB"), parts.files)
        assertEquals(listOf("s1"), parts.screens)
        assertEquals("old question", parts.words)
        assertTrue(parts.canSave(""))

        val recomposed = parts.compose("updated question", null)
        val reparsed = EditableMessageParts.parse(recomposed)
        assertEquals(page, reparsed.page)
        assertNull(reparsed.quote)
        assertEquals(listOf("/workspace/inbox/a.pdf" to "2 KB"), reparsed.files)
        assertEquals(listOf("s1"), reparsed.screens)
        assertEquals("updated question", reparsed.words)

        // 不带附件行的这句话:网页、引用、屏幕都在,文件行另由带附件发送接回去
        val bare = EditableMessageParts.parse(parts.withoutFiles())
        assertEquals(page, bare.page)
        assertEquals(quotes, bare.quote)
        assertTrue(bare.files.isEmpty())
        assertEquals(listOf("s1"), bare.screens)
        assertEquals("old question", bare.words)

        val plainParts = EditableMessageParts.parse("plain text")
        assertFalse(plainParts.canSave("   "))
        assertTrue(plainParts.canSave("new text"))
    }

    @Test fun editingTheBodyAndResendingPreserveUserNoteEvidence() {
        val quotes = QuoteMessage.Quotes(QuoteMessage.From.Mika, listOf(
            QuoteMessage.AnnotatedQuote("原文一", "不吃香菜"),
            QuoteMessage.AnnotatedQuote("原文二", "不要辣"),
        ))
        val raw = QuoteMessage.compose(quotes, "继续")
        val parts = EditableMessageParts.parse(raw)
        assertEquals(raw, parts.compose(parts.words, parts.quote))
        val saved = parts.compose("重试", parts.quote)
        val resent = EditableMessageParts.parse(saved).withoutFiles()
        assertEquals("不吃香菜\n不要辣\n重试", com.wangzan101.mika.core.agent.UserWords.saidToDesk(resent))
    }
}
