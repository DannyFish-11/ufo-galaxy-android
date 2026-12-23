package com.wangzan101.mika.chat.ui

import com.wangzan101.mika.cap.phone.setup.PhoneSetupPrompt
import com.wangzan101.mika.cap.sandbox.SharedFile
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.task.SteerNote
import com.wangzan101.mika.task.SteerState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChatRowsTest {
    private fun count(
        exchanges: List<Exchange>,
        phoneSetupRow: Int? = null,
        hasBlocked: Boolean = false,
    ) = chatItemCount(exchanges, kept = null, phoneSetupRow, hasBlocked)

    @Test
    fun fixedReminderKeepsItsReceiptIdWithoutAnExpiredRunLink() {
        val id = "reminder:plan:100"
        for (status in listOf("succeeded", "failed", "unverified")) {
            val ex = ChatReduce.fromTurn(Turn("提醒", "喝水", status, runId = id))
            assertEquals(id, ex.runId)
            assertNull(ex.recordedRun)
            assertEquals(listOf("u0", "r0"), chatItemKeys(listOf(ex), null, null, false))
        }
        // 有真实运行记录的定时任务仍能查看过程。
        val task = ChatReduce.fromTurn(Turn("查天气", "晴", "succeeded", runId = "run-1"))
        assertEquals("run-1", task.recordedRun)
        assertEquals(listOf("u0", "s0", "r0"), chatItemKeys(listOf(task), null, null, false))
    }

    /** 「未能启动」「结果待确认」是 App 直接写进对话的说明轮,编号下没有运行记录:和固定提醒一样不出「查看过程」。
     *  「任务中断」那一轮的编号前面挂着真实运行的编号:记录在,给那个。 */
    @Test
    fun scheduleNoticesWithoutARecordHaveNoRunLinkAndTheInterruptedOnePointsAtItsRun() {
        for ((id, status) in listOf("schedule-failed:p:1" to "failed", "schedule-uncertain:p:1" to "unverified")) {
            val ex = ChatReduce.fromTurn(Turn("每天九点查天气", "没能启动", status, runId = id))
            assertEquals(id, ex.runId)
            assertNull(ex.recordedRun)
            assertEquals(listOf("u0", "r0"), chatItemKeys(listOf(ex), null, null, false))
        }
        val interrupted = ChatReduce.fromTurn(Turn("查天气", "任务中断了", "failed", runId = "interrupted:run-7"))
        assertEquals("run-7", interrupted.recordedRun)
        assertEquals(listOf("u0", "s0", "r0"), chatItemKeys(listOf(interrupted), null, null, false))
    }

    @Test
    fun emptyAndBlockedStatesHaveTheirActualRows() {
        assertEquals(1, count(emptyList()))
        assertEquals(1, count(emptyList(), hasBlocked = true))
        assertEquals(1, count(emptyList(), phoneSetupRow = -1, hasBlocked = true))
    }

    @Test
    fun appendedTurnAdvancesTheTailBeforeLazyListMeasuresIt() {
        val previous = List(30) { Exchange("问题 $it", emptyList(), ExchangeStatus.Done("回答 $it", null), live = false) }
        val oldTail = count(previous) - 1
        val sent = previous + Exchange("刚发送的新一轮", emptyList(), ExchangeStatus.Working, live = true)
        // 新一轮是用户气泡、任务卡片、回答三项。这个目标只依赖当前状态,与旧布局里有几项无关。
        assertEquals(oldTail + 3, count(sent) - 1)
    }

    @Test
    fun streamingAnswerAndOptionalRowsStayAlignedWithTheDsl() {
        val working = Exchange("问", emptyList(), ExchangeStatus.Working, live = true, draft = "正在回答")
        // 原话、任务卡片、正在长出来的回答、回答
        assertEquals(4, count(listOf(working)))
        // 办完:原话、收起的那一行(有运行记录可看)、回答
        val done = working.copy(status = ExchangeStatus.Done("回答", null), draft = null, runId = "run")
        assertEquals(3, count(listOf(done)))
        assertEquals(4, count(listOf(done), phoneSetupRow = -1))
        assertEquals(5, count(listOf(done), phoneSetupRow = -1, hasBlocked = true))
    }

    @Test
    fun setupLineFollowsTheTurnThatNeededThePhone() {
        val first = Exchange("开应用", emptyList(), ExchangeStatus.Failed("手机操作没准备好"), live = false, runId = "run-1")
        val second = Exchange("聊两句", emptyList(), ExchangeStatus.Done("好的", null), live = false, runId = "run-2")
        val both = listOf(first, second)
        // 挂在触发它的那一轮后面:第一轮后面多一行,末尾没有
        assertEquals(
            listOf("u0", "s0", "r0", "ps0", "u1", "s1", "r1"),
            chatItemKeys(both, kept = null, phoneSetupRow = phoneSetupRow(PhoneSetupPrompt.Need("c", "run-1"), "c", both), hasBlocked = false),
        )
        // 配不上具体轮次(编号还没同步进来):照旧挂在最后
        assertEquals(
            listOf("u0", "s0", "r0", "u1", "s1", "r1", "phone-setup"),
            chatItemKeys(both, kept = null, phoneSetupRow = phoneSetupRow(PhoneSetupPrompt.Need("c", "run-9"), "c", both), hasBlocked = false),
        )
    }

    @Test
    fun setupLineStaysOutOfOtherConversationsAndEmptyLists() {
        val ex = Exchange("问", emptyList(), ExchangeStatus.Done("答", null), live = false, runId = "run-1")
        val list = listOf(ex)
        // 别的对话触发的:这里不显示
        assertEquals(null, phoneSetupRow(PhoneSetupPrompt.Need("other", "run-1"), "c", list))
        // 本对话、编号对得上:跟在那轮后面
        assertEquals(0, phoneSetupRow(PhoneSetupPrompt.Need("c", "run-1"), "c", list))
        // 本对话、编号对不上或没开出记录:挂最后
        assertEquals(-1, phoneSetupRow(PhoneSetupPrompt.Need("c", "run-9"), "c", list))
        assertEquals(-1, phoneSetupRow(PhoneSetupPrompt.Need("c", null), "c", list))
        // 没有触发、没有轮次:都不显示
        assertEquals(null, phoneSetupRow(null, "c", list))
        assertEquals(null, phoneSetupRow(PhoneSetupPrompt.Need("c", "run-1"), "c", emptyList()))
    }

    @Test
    fun keysListRowsInTheSameOrderTheDslEmitsThem() {
        val working = Exchange("问", emptyList(), ExchangeStatus.Working, live = true, draft = "正在回答")
        assertEquals(listOf("u0", "s0", "d0", "r0"), chatItemKeys(listOf(working), kept = null, phoneSetupRow = null, hasBlocked = false))

        val steer = SteerNote("s1", "改成靠窗", SteerState.Joined, interrupted = "被打断", finished = "正在改")
        val done = Exchange(
            "买票", emptyList(), ExchangeStatus.Done("完成", null), live = false, runId = "run",
            steers = listOf(steer),
            files = listOf(SharedFile("a.txt", 1L, "a.txt", "content://a")),
        )
        assertEquals(
            listOf("u0", "m0-s1", "s0", "r0", "f0"),
            chatItemKeys(listOf(done), kept = null, phoneSetupRow = null, hasBlocked = false),
        )
    }

    @Test
    fun targetKeysPointAtTheRenderedRow() {
        val steer = SteerNote("s1", "改成靠窗", SteerState.Joined, interrupted = "被打断", finished = "正在改")
        val done = Exchange(
            "买票", emptyList(), ExchangeStatus.Done("完成", null), live = false, runId = "run",
            steers = listOf(steer),
            files = listOf(SharedFile("a.txt", 1L, "a.txt", "content://a")),
        )
        val list = listOf(done)
        assertEquals("u0", chatTargetKey(list, ChatTarget.Message(0, null)))
        assertEquals("m0-s1", chatTargetKey(list, ChatTarget.Message(0, 0)))
        assertEquals("u0", chatTargetKey(list, ChatTarget.Reply(0, 0, interrupted = false)))
        assertEquals("u0", chatTargetKey(list, ChatTarget.Reply(0, 0, interrupted = true)))
        assertEquals("f0", chatTargetKey(list, ChatTarget.Files(0)))
        assertEquals("r0", chatTargetKey(list, ChatTarget.Status(0)))
        assertNull(chatTargetKey(list, ChatTarget.Message(1, null)))
    }

    @Test
    fun withdrawnSteerFallsBackToTheTurnStart() {
        val withdrawn = SteerNote("s1", "撤回的话", SteerState.Withdrawn)
        val done = Exchange("问", emptyList(), ExchangeStatus.Done("答", null), live = false, steers = listOf(withdrawn))
        assertEquals("u0", chatTargetKey(listOf(done), ChatTarget.Message(0, 0)))
    }
}
