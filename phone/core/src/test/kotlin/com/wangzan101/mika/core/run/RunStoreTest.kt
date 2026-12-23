package com.wangzan101.mika.core.run

import org.junit.Assert.assertEquals
import org.junit.Test

class RunStoreTest {
    @Test fun recoveryMarksOnlyUnfinishedRunsAndNeverRestartsThem() {
        val store = MemoryRunStore()
        val running = StoredRun(RunId("a"), "thread", "send a note", RunPhase.Running, roundInProgress = true)
        val completed = StoredRun(RunId("b"), "thread", "read a file", RunPhase.Ended, reply = "done")
        store.save(running)
        store.save(completed)

        assertEquals(listOf(running), store.interruptUnfinished())
        assertEquals(RunPhase.Interrupted, store.get(running.id)?.phase)
        assertEquals(completed, store.get(completed.id))
        assertEquals(emptyList<StoredRun>(), store.interruptUnfinished())
    }

    // 重启善后和任务服务销毁都走这一个调用:排着队、没开始的定时运行留给定时一侧,其他没结束的(含排队的普通任务)照旧标中断
    @Test fun queuedScheduledRunsAreLeftForTheSchedulerOnEveryInterruptPath() {
        val store = MemoryRunStore()
        val queuedPlan = StoredRun(RunId("q"), "thread", "check weather", RunPhase.Queued, triggerWindowKey = "plan:1")
        val startedPlan = StoredRun(RunId("s"), "thread", "check weather", RunPhase.Running, triggerWindowKey = "plan:2")
        val queuedChat = StoredRun(RunId("c"), "thread", "send a note", RunPhase.Queued)
        listOf(queuedPlan, startedPlan, queuedChat).forEach(store::save)

        assertEquals(setOf(startedPlan.id, queuedChat.id), store.interruptUnfinished().map { it.id }.toSet())
        assertEquals(RunPhase.Queued, store.get(queuedPlan.id)?.phase)
    }

    // 接手约定:新登记的定时运行替下同时段还没开始过的记录(交接记录、重启前的排队运行);别的时段、已有记录的更新不受影响
    @Test fun newScheduledRunTakesOverTheNeverStartedRecordOfItsWindow() {
        val store = MemoryRunStore()
        val handoff = StoredRun(RunId("handoff"), "thread", "check weather", RunPhase.Queued, triggerWindowKey = "plan:1")
        val otherPlan = handoff.copy(id = RunId("other"), triggerWindowKey = "plan:2")
        listOf(handoff, otherPlan).forEach(store::save)
        store.save(otherPlan.copy(goal = "updated"))
        assertEquals(RunPhase.Queued, store.get(handoff.id)?.phase)

        val started = StoredRun(RunId("run"), "thread", "check weather", RunPhase.Preparing, triggerWindowKey = "plan:1")
        store.save(started)

        assertEquals(listOf(otherPlan.copy(goal = "updated"), started), store.all())
    }
}
