package com.wangzan101.mika.task.ui

import com.wangzan101.mika.core.trigger.MemoryTriggerStore
import com.wangzan101.mika.core.trigger.TriggerDefinition
import com.wangzan101.mika.core.trigger.TriggerSnapshot
import com.wangzan101.mika.core.trigger.TriggerWindow
import com.wangzan101.mika.core.trigger.TriggerWindowState
import com.wangzan101.mika.core.trigger.canToggle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 计划页的分段与行状态:一次性计划到点被认领后 enabled 已是 false,但这一次还在跑,不能算已完成/已暂停。 */
class PlanSectionTest {
    private fun oneShot(enabled: Boolean = true, nextAtMs: Long = 1_000L) =
        TriggerDefinition(id = "once", threadId = "thread", goal = "提醒我", nextAtMs = nextAtMs, enabled = enabled)

    private fun window(state: TriggerWindowState, dueAtMs: Long) =
        TriggerWindow(triggerId = "once", dueAtMs = dueAtMs, claimedAtMs = dueAtMs, state = state)

    // 和调度器一样:一次性计划到点被 claimDue 认领,enabled 置 false;派发后窗口是 Dispatched
    private fun claimedOneShot(due: Long, state: TriggerWindowState): TriggerSnapshot {
        val store = MemoryTriggerStore(TriggerSnapshot(listOf(oneShot(nextAtMs = due)), emptyList()))
        val claimed = store.claimDue(due).single()
        store.mark(claimed.key, state)
        return store.snapshot()
    }

    @Test fun dispatchedOneShotIsRunningNotCompleted() {
        val due = 1_000L
        val snapshot = claimedOneShot(due, TriggerWindowState.Dispatched)
        val plan = snapshot.triggers.single()
        val last = latestPlanWindow(snapshot.windows, plan.id)

        assertFalse("认领后一次性计划已被调度器关掉", plan.enabled)
        assertEquals(TriggerWindowState.Dispatched, last?.state)
        assertEquals(PlanSection.Running, planSection(plan, snapshot.windows, due + 1))
        assertNotEquals(PlanSection.Completed, planSection(plan, snapshot.windows, due + 1))
        assertEquals(PlanRowStatus.RunningNow, planRowStatus(plan, last))
    }

    @Test fun claimedAndActionDispatchedOneShotsAreRunningToo() {
        val due = 1_000L
        for (state in listOf(TriggerWindowState.Claimed, TriggerWindowState.ActionDispatched)) {
            val snapshot = claimedOneShot(due, state)
            val plan = snapshot.triggers.single()
            assertEquals(state.name, PlanSection.Running, planSection(plan, snapshot.windows, due + 1))
            assertEquals(state.name, PlanRowStatus.RunningNow, planRowStatus(plan, snapshot.windows.single()))
        }
    }

    // 用户手动暂停的计划(还没到点、循环计划、日历计划)照旧归已停止;没有窗口时行状态仍是已暂停
    @Test fun pausedPlansStayStopped() {
        val pausedOnce = oneShot(enabled = false, nextAtMs = 5_000L)
        assertEquals(PlanSection.Stopped, planSection(pausedOnce, emptyList(), 1_000L))
        assertEquals(PlanRowStatus.Paused, planRowStatus(pausedOnce, null))

        // nextAt 已过也仍归已停止:有间隔的计划不会被当成一次性计划完成
        val pausedInterval = pausedOnce.copy(id = "interval", intervalMs = 60_000L)
        assertEquals(PlanSection.Stopped, planSection(pausedInterval, emptyList(), 5_000L))
        assertEquals(PlanSection.Stopped, planSection(pausedInterval, emptyList(), 9_999L))
        assertEquals(PlanRowStatus.Paused, planRowStatus(pausedInterval, null))

        // 日历计划同理,不能被「过期的单次计划」判定吞掉
        val pausedCalendar = pausedOnce.copy(
            id = "calendar", calendarTime = "08:00", calendarZone = "Asia/Shanghai",
            calendarDays = listOf(1, 2, 3, 4, 5, 6, 7),
        )
        assertEquals(PlanSection.Stopped, planSection(pausedCalendar, emptyList(), 9_999L))
        assertEquals(PlanRowStatus.Paused, planRowStatus(pausedCalendar, null))
    }

    // 真正跑完送达、或失败/跳过后保留的一次性计划照旧归已完成
    @Test fun finishedOneShotStaysCompleted() {
        val due = 1_000L
        val plan = oneShot(enabled = false, nextAtMs = due)
        val expected = mapOf(
            TriggerWindowState.Delivered to PlanRowStatus.Done,
            TriggerWindowState.Failed to PlanRowStatus.Failed,
            TriggerWindowState.Skipped to PlanRowStatus.Checked,
        )
        for ((state, status) in expected) {
            val w = window(state, due)
            assertEquals(state.name, PlanSection.Completed, planSection(plan, listOf(w), due + 1))
            assertEquals(state.name, status, planRowStatus(plan, w))
        }
    }

    // 手动执行结束得早、原时段之后才被认领时,最近一次按认领时间选到在途的那次:分段、行状态、轮询都看它
    @Test fun latestWindowPicksTheInFlightOneAfterAManualRun() {
        val due = 8_000L
        val manualAt = 8_300L
        val scheduledAt = 9_000L
        val plan = oneShot(nextAtMs = due)
        val store = MemoryTriggerStore(TriggerSnapshot(listOf(plan), emptyList()))
        val manual = store.claimNow(plan.id, manualAt)!!
        store.mark(manual.key, TriggerWindowState.Delivered)
        // 原时段到点被认领(手动执行不删这条计划,也不改 nextAt)
        val scheduled = store.claimDue(scheduledAt).single()
        store.mark(scheduled.key, TriggerWindowState.Dispatched)
        val snapshot = store.snapshot()
        val claimed = snapshot.triggers.single()

        assertFalse(claimed.enabled)
        assertEquals(2, snapshot.windows.size)
        val latest = latestPlanWindow(snapshot.windows, claimed.id)
        assertEquals(TriggerWindowState.Dispatched, latest?.state)
        assertEquals(due, latest?.dueAtMs)
        assertEquals(PlanSection.Running, planSection(claimed, snapshot.windows, scheduledAt + 1))
        assertEquals(PlanRowStatus.RunningNow, planRowStatus(claimed, latest))
        // 旧逻辑按 dueAt 选到已送达的手动执行窗口,会停止轮询
        assertTrue(PlanRunsInFlight().check(snapshot, scheduledAt))
    }

    // 没有在途窗口时,最近一次按认领时间、再按到期时间取(和列表的运行记录排序一致)
    @Test fun latestWindowWithoutInFlightUsesClaimedTimeFirst() {
        val older = TriggerWindow("once", dueAtMs = 100L, claimedAtMs = 100L, state = TriggerWindowState.Delivered)
        val newer = TriggerWindow("once", dueAtMs = 90L, claimedAtMs = 200L, state = TriggerWindowState.Failed)
        assertEquals(newer, latestPlanWindow(listOf(older, newer), "once"))
    }

    // 更晚认领、已经结束的窗口仍是最近一次:更早的未收尾记录不能盖住它,否则分段、行状态和轮询会互相矛盾
    @Test fun newerSettledWindowWinsOverAnOlderUnfinishedOne() {
        val stale = TriggerWindow("once", dueAtMs = 1_000L, claimedAtMs = 1_000L, state = TriggerWindowState.Claimed)
        val newer = TriggerWindow("once", dueAtMs = 2_000L, claimedAtMs = 2_000L, state = TriggerWindowState.Failed)
        val snapshot = TriggerSnapshot(listOf(oneShot(enabled = false, nextAtMs = 1_000L)), listOf(stale, newer))
        val plan = snapshot.triggers.single()
        val latest = latestPlanWindow(snapshot.windows, plan.id)
        assertEquals(newer, latest)
        assertEquals(PlanSection.Completed, planSection(plan, snapshot.windows, 3_000L))
        assertEquals(PlanRowStatus.Failed, planRowStatus(plan, latest))
        assertFalse(PlanRunsInFlight().check(snapshot, 3_000L))
    }

    // 过期的一次性计划即使因为手动执行进了「运行中」也不能拨开:
    // 打开会按过期的 nextAt 重新排闹钟,手动执行结束后误触发
    @Test fun expiredOneShotCannotBeToggledBackOn() {
        val due = 8_000L
        val plan = oneShot(enabled = false, nextAtMs = due)
        val store = MemoryTriggerStore(TriggerSnapshot(listOf(plan), emptyList()))
        val runNow = store.claimNow(plan.id, 9_000L)!!
        val snapshot = store.snapshot()
        val expired = snapshot.triggers.single()

        assertEquals(TriggerWindowState.Claimed, runNow.state)
        assertEquals(PlanSection.Running, planSection(expired, snapshot.windows, 10_000L))
        // 这次窗口的 dueAt 与 nextAt 不同,只看 slotTaken 会放行
        assertTrue(expired.canToggle(snapshot.windows))
        assertFalse(canTogglePlan(expired, snapshot.windows, 10_000L))
        // 没有在途窗口的过期一次性计划同样不可拨
        assertFalse(canTogglePlan(expired, emptyList(), 10_000L))
    }

    // 循环计划和还没到点的计划保持原行为,照常可以拨
    @Test fun recurringAndNotYetDuePlansKeepTheirToggle() {
        val interval = oneShot(enabled = false, nextAtMs = 5_000L).copy(id = "interval", intervalMs = 60_000L)
        assertTrue(canTogglePlan(interval, emptyList(), 9_999L))

        val notDue = oneShot(enabled = false, nextAtMs = 5_000L)
        assertTrue(canTogglePlan(notDue, emptyList(), 1_000L))
    }

    // 别的计划的在途窗口不改变这个计划的分段
    @Test fun anotherPlansInFlightWindowDoesNotAffectClassification() {
        val other = oneShot(enabled = false, nextAtMs = 5_000L).copy(id = "other")
        val otherInFlight = TriggerWindow("a", dueAtMs = 1_000L, claimedAtMs = 1_000L, state = TriggerWindowState.Dispatched)
        assertEquals(PlanSection.Stopped, planSection(other, listOf(otherInFlight), 2_000L))
        assertNull(latestPlanWindow(listOf(otherInFlight), other.id))
        assertEquals(PlanRowStatus.Paused, planRowStatus(other, null))
    }
}
