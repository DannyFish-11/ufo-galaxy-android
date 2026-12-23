package com.wangzan101.mika.task

import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.chat.ui.ChatReduce
import com.wangzan101.mika.chat.ui.ExchangeStatus
import com.wangzan101.mika.chat.ui.directCardShown
import com.wangzan101.mika.chat.ui.recordedRun
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.core.run.DeliveryState
import com.wangzan101.mika.core.trigger.TriggerDefinition
import com.wangzan101.mika.core.trigger.TriggerEngine
import com.wangzan101.mika.core.trigger.TriggerWindowState
import com.wangzan101.mika.i18n.ChineseTexts
import com.wangzan101.mika.core.run.RunId
import com.wangzan101.mika.core.run.RunPhase
import com.wangzan101.mika.core.run.StoredRun
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * 定时任务运行期间对话被删、随后中断恢复补写「结果不明」:补写带上运行创建时的对话代次,
 * 已删的对话不复活;同代次(没删过)的对话照常写入。
 */
class TriggerRuntimeTest {
    @get:Rule val tmp = TemporaryFolder()

    @get:Rule val texts = ChineseTexts()

    @Test fun pendingAndUncertainReminderReceiptsNeverShowTaskCompletion() {
        val store = FileTriggerStore(tmp.newFolder().resolve("triggers.json"))
        val conversations = ConversationStore(tmp.newFolder())
        val plan = TriggerDefinition("p", thread, "提醒", 100L, reminderText = "喝水")
        store.upsert(plan)
        val window = store.claimDue(100L).single()
        for (result in listOf(DeliveryState.Pending, DeliveryState.Uncertain)) {
            recordReminder(store, conversations, plan, window.key, conversations.epoch(thread), result)
            val ex = ChatReduce.fromTurn(conversations.turns(thread).single())
            assertEquals("reminder:${window.key}", ex.runId)
            assertFalse(directCardShown(ex))
            assertNull(ex.recordedRun)
            val reply = ex.status as ExchangeStatus.Done
            assertFalse(reply.verified)
            assertNull(reply.unverifiedLine)
            assertEquals("定时任务结果待确认\n喝水", reply.answer)
        }
        val task = ChatReduce.fromTurn(Turn("查天气", "晴", "unverified", runId = "run-1"))
        assertTrue(directCardShown(task))
        assertEquals("run-1", task.recordedRun)
        assertTrue((task.status as ExchangeStatus.Done).unverifiedLine != null)
    }

    @Test fun onlyConfirmedDeliveryRetiresAOneShotReminder() {
        for (result in listOf(DeliveryState.Delivered, DeliveryState.Failed, DeliveryState.Uncertain)) {
            val file = tmp.newFolder().resolve("triggers.json")
            val store = FileTriggerStore(file)
            val conversations = ConversationStore(tmp.newFolder())
            val plan = TriggerDefinition("p", thread, "提醒", 100L, reminderText = "喝水")
            store.upsert(plan)
            // 渠道回执在派发之后到达。下面再投一遍闹钟广播,不能重复写对话。
            val engine = TriggerEngine(store, {}) { t, w ->
                recordReminder(store, conversations, t, w.key, conversations.epoch(thread), DeliveryState.Pending)
            }
            engine.fire(100L)
            assertEquals("unverified", conversations.turns(thread).single().status)
            val window = store.windows().single()
            assertEquals(TriggerWindowState.Dispatched, window.state)
            recordReminder(store, conversations, plan, window.key, conversations.epoch(thread), result)
            engine.fire(101L)
            val saved = FileTriggerStore(file)
            val turn = conversations.turns(thread).single()
            assertTrue("喝水" in turn.outcome)
            when (result) {
                DeliveryState.Delivered -> {
                    assertEquals("succeeded", turn.status)
                    assertNull(saved.get(plan.id))
                }
                DeliveryState.Failed -> {
                    assertEquals("failed", turn.status)
                    assertTrue("提醒未送达" in turn.outcome)
                    assertEquals(TriggerWindowState.Failed, saved.windows().single().state)
                    assertFalse(saved.get(plan.id)!!.enabled)
                }
                else -> {
                    assertEquals("unverified", turn.status)
                    assertEquals(TriggerWindowState.Unknown, saved.windows().single().state)
                    assertFalse(saved.get(plan.id)!!.enabled)
                }
            }
        }
    }

    @Test fun lateChannelReceiptKeepsTheNextReminderAndDoesNotReviveDeletedChat() {
        val store = FileTriggerStore(tmp.newFolder().resolve("triggers.json"))
        val conversations = ConversationStore(tmp.newFolder())
        val plan = TriggerDefinition("p", thread, "提醒", 100L, intervalMs = 60_000L, reminderText = "喝水")
        store.upsert(plan)
        val window = store.claimDue(100L).single()
        store.mark(window.key, TriggerWindowState.Dispatched)
        val epoch = conversations.epoch(thread)
        conversations.append(thread, Turn("before", "ok", "succeeded"))
        conversations.delete(thread)
        recordReminder(store, conversations, plan, window.key, epoch, DeliveryState.Delivered)
        assertFalse(conversations.exists(thread))
        assertEquals(60_100L, store.get(plan.id)!!.nextAtMs)
        assertEquals(TriggerWindowState.Delivered, store.windows().single().state)
    }

    private val key = "plan:2026-12-05T08:00"
    private val thread = "thread-plan"
    private val message = "这次运行中断了，结果不明。"
    private val runId = "schedule-uncertain:$key"

    private fun storedRun(threadId: String, epoch: Long) = StoredRun(
        RunId("run-$threadId"), threadId, "看天气", RunPhase.Interrupted, triggerWindowKey = key, epoch = epoch,
    )

    @Test fun uncertainTurnCarriesTheRunEpochSoADeletedConversationStaysDeleted() {
        val dir = tmp.newFolder()
        val beforeRestart = ConversationStore(dir)
        beforeRestart.append(thread, Turn("看天气", "晴", "succeeded"))
        val epoch = beforeRestart.epoch(thread)
        beforeRestart.delete(thread)

        // 进程重启后恢复:新开的一份 ConversationStore,进程内没有 deleted 墓碑,只剩盘上的代次;
        // 运行在删除前创建,账本里记的是删前的代次,这次补写作废
        val restarted = ConversationStore(dir)
        writeUncertainTurn(listOf(storedRun(thread, epoch)), restarted, thread, "看天气", message, key)

        assertFalse(restarted.exists(thread))
        assertTrue(restarted.turns(thread).isEmpty())
        assertTrue(restarted.list().isEmpty())
        assertEquals(epoch + 1, restarted.epoch(thread))

        // 对照:没删过、代次一致时照常写入
        val liveThread = "thread-live"
        beforeRestart.append(liveThread, Turn("看天气", "晴", "succeeded"))
        val liveEpoch = beforeRestart.epoch(liveThread)
        writeUncertainTurn(listOf(storedRun(liveThread, liveEpoch)), restarted, liveThread, "看天气", message, key)

        val written = restarted.turns(liveThread).single { it.runId == runId }
        assertEquals("unverified", written.status)
        assertEquals(message, written.outcome)
        assertEquals("看天气", written.userText)
    }

    // 重启恢复时:这个时段派出去的那次任务还排着队、一次都没开始执行 → 重新派发,不当成结果不明
    @Test fun onlyARunStillQueuedBeforeItStartedIsRestarted() {
        val queued = StoredRun(RunId("run-queued"), thread, "看天气", RunPhase.Queued, triggerWindowKey = key)
        assertEquals(queued.id, neverStartedScheduledRun(listOf(queued), key)?.id)

        // 开跑过的、善后已标中断的照旧按结果不明交代;别的计划、账本里没有记录的也一样
        assertNull(neverStartedScheduledRun(listOf(queued.copy(phase = RunPhase.Running)), key))
        assertNull(neverStartedScheduledRun(listOf(queued.copy(phase = RunPhase.Interrupted)), key))
        assertNull(neverStartedScheduledRun(listOf(queued.copy(triggerWindowKey = "plan:other")), key))
        assertNull(neverStartedScheduledRun(emptyList(), key))
    }

    // 派发到任务服务登记之间进程被杀:交接记录已在盘上,恢复时按排队重派(不报结果待确认);
    // 首次派发、条件计划的动作派发、重启后重派都是同一条记录,任务服务登记新运行时同一次写盘替下它
    @Test fun handoffSurvivesAKillBeforeRegistrationAndIsReplacedWhenTheRunRegisters() {
        val file = tmp.newFolder().resolve("runs.json")
        FileRunStateStore(file).save(triggerHandoff(key, thread, "看天气", epoch = 3))

        val afterKill = FileRunStateStore(file)
        val pending = neverStartedScheduledRun(afterKill.all(), key)
        assertEquals(RunId("trigger-handoff:$key"), pending?.id)
        assertEquals(3L, pending?.epoch)

        val center = TaskRegistry({ ParallelLimit(2, null) }, { it }, { "run:$it" }, store = afterKill) { c, _ -> c }
        center.tryStart(thread, "看天气", queueInConversation = true, triggerWindowKey = key)

        val reopened = FileRunStateStore(file).all()
        assertEquals(listOf(RunId("run:$thread")), reopened.filter { it.triggerWindowKey == key }.map { it.id })
        assertNull(neverStartedScheduledRun(reopened, key))
    }
}
