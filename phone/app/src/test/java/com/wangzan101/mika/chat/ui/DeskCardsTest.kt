package com.wangzan101.mika.chat.ui

import com.wangzan101.mika.R
import com.wangzan101.mika.core.frontdesk.DeskStep
import com.wangzan101.mika.core.frontdesk.DeskTaskPhase
import com.wangzan101.mika.core.frontdesk.DeskTaskView
import com.wangzan101.mika.core.run.record.RunEvent
import com.wangzan101.mika.i18n.ChineseTexts
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.ui.components.StepState as TimelineState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** 前台派出的每件事挂在第一次派出它的那一轮下面一张卡片,行 key 跟着这份算(自动滚到末尾、跳到卡片都按它数)。 */
class DeskCardsTest {
    @get:Rule val texts = ChineseTexts()

    private fun view(id: String, state: DeskTaskPhase = DeskTaskPhase.Running) = DeskTaskView(id, "任务 $id", state, null, null)
    private fun ask(goal: String, vararg tasks: String) = Exchange(goal, emptyList(), ExchangeStatus.Done("", null), live = false, deskReply = "好的", deskTasks = tasks.toList())

    @Test fun eachTaskCardSitsUnderTheTurnThatSentIt() {
        val turns = listOf(ask("点咖啡", "a"), ask("查车票", "b", "c"))
        val desk = DeskCards.of(turns, listOf(view("a"), view("b"), view("c", DeskTaskPhase.NeedsYou)))
        assertEquals(
            listOf("u0", "r0", "dt-a", "u1", "r1", "dt-b", "dt-c"),
            chatItemKeys(turns, kept = null, phoneSetupRow = null, hasBlocked = false, desk = desk),
        )
        assertEquals(setOf("a", "b", "c"), desk.carded)
    }

    /** 汇报那一行的第一件是被汇报的那件,卡片还在它原来那一轮;同一件出现两次只挂一次;前台名单上没有的不画。 */
    @Test fun reportsAndRepeatsDoNotDuplicateCards() {
        val report = Exchange("", emptyList(), ExchangeStatus.Done("", null), live = false, deskReply = "办好了", deskTasks = listOf("a", "d"))
        val turns = listOf(ask("点咖啡", "a"), report, ask("再点一杯", "a", "gone"))
        val desk = DeskCards.of(turns, listOf(view("a", DeskTaskPhase.Done), view("d")))
        assertEquals(
            listOf("u0", "r0", "dt-a", "r1", "dt-d", "u2", "r2"),
            chatItemKeys(turns, kept = null, phoneSetupRow = null, hasBlocked = false, desk = desk),
        )
    }

    @Test fun failedAndDeclinedStepsKeepTheirExplanationEvenWhenLastOrWaiting() {
        val steps = deskActionSteps(listOf(
            RunEvent.Activity(100, 1, "act", "phone_tap", effect = "changed"),
            RunEvent.Activity(200, 2, "act", "phone_tap", effect = "operation_failed", failed = true),
            RunEvent.Activity(300, 3, "act", "memory_save", effect = "sensitive", failed = true),
        ), { if (it == "phone_tap") "点击" else "记住" }, { it })
        assertEquals(listOf(
            DeskStep("点击", 100, actionStep = 1),
            DeskStep("点击 · ${tr(R.string.step_failed)}", 200, failed = true, actionStep = 2),
            DeskStep("记住 · ${tr(R.string.step_declined_sensitive)}", 300, failed = true, actionStep = 3),
        ), steps)
        assertEquals(TimelineState.Failed, steps[1].cardState(last = false, waiting = false))
        assertEquals(TimelineState.Failed, steps[2].cardState(last = true, waiting = true))
        assertEquals(TimelineState.Done, steps[0].cardState(last = false, waiting = false))
        assertEquals(TimelineState.Current, steps[0].cardState(last = true, waiting = false))
        assertEquals(TimelineState.Paused, steps[0].cardState(last = true, waiting = true))
    }

    @Test fun rawUrlAndUnknownToolStayOutOfActionText() {
        val attempt = RunEvent.Activity(100, 1, "act", "private_tool", "https://example.org/path?token=secret", failed = true)
        val step = deskActionSteps(listOf(attempt), { it }, { it }).single()
        assertEquals("其他操作 · example.org · 没成功", step.text)
    }
}
