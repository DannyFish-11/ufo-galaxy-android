package com.wangzan101.mika.task.ui

import com.wangzan101.mika.core.trigger.TriggerWindow
import com.wangzan101.mika.core.trigger.TriggerWindowState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlanFailureReasonTest {
    private fun window(state: TriggerWindowState, reason: String?) =
        TriggerWindow(triggerId = "p1", dueAtMs = 1L, claimedAtMs = 1L, state = state, reason = reason)

    /** 计划页显示失败原因（设计稿 §17 第 2 条）：没成功的那一次记下了原因就带上。 */
    @Test fun failedWindowShowsItsRecordedReason() {
        assertEquals("模型没配好", failedReason(window(TriggerWindowState.Failed, "模型没配好")))
    }

    /** 没记原因（或只有空白）的照旧只写「没成功」；原因里的换行压成一行，列表里不撑高。 */
    @Test fun blankReasonsAndOtherStatesShowNoReason() {
        assertNull(failedReason(window(TriggerWindowState.Failed, null)))
        assertNull(failedReason(window(TriggerWindowState.Failed, "  \n ")))
        assertNull(failedReason(window(TriggerWindowState.Skipped, "condition_not_met")))
        assertEquals("网页打不开 换个时间再试", failedReason(window(TriggerWindowState.Failed, " 网页打不开\n换个时间再试 ")))
    }
}
