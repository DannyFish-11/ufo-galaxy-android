package com.ufo.galaxy.runtime

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 对仍在使用的 [ReconciliationSignal] 的检查。
 *
 * 原来这里还测一批只有测试在用、从没进过安装包的契约类，它们已随代码删除。
 */
class Pr8ParticipantProgressFeedbackTest {

    // ═══════════════════════════════════════════════════════════════════════
    // ReconciliationSignal — progress payload key constants
    // ═══════════════════════════════════════════════════════════════════════

    @Test
    fun `ReconciliationSignal KEY_CHECKPOINT_ID is non-blank`() {
        assertTrue(ReconciliationSignal.KEY_CHECKPOINT_ID.isNotBlank())
    }

    @Test
    fun `ReconciliationSignal KEY_STEP_INDEX is non-blank`() {
        assertTrue(ReconciliationSignal.KEY_STEP_INDEX.isNotBlank())
    }

    @Test
    fun `ReconciliationSignal KEY_TOTAL_STEPS is non-blank`() {
        assertTrue(ReconciliationSignal.KEY_TOTAL_STEPS.isNotBlank())
    }

    @Test
    fun `ReconciliationSignal KEY_SUBTASK_INDEX is non-blank`() {
        assertTrue(ReconciliationSignal.KEY_SUBTASK_INDEX.isNotBlank())
    }

    @Test
    fun `ReconciliationSignal KEY_SUBTASK_TOTAL is non-blank`() {
        assertTrue(ReconciliationSignal.KEY_SUBTASK_TOTAL.isNotBlank())
    }

    @Test
    fun `ReconciliationSignal KEY_SUBTASK_STATUS is non-blank`() {
        assertTrue(ReconciliationSignal.KEY_SUBTASK_STATUS.isNotBlank())
    }

    @Test
    fun `ReconciliationSignal KEY_SUBTASK_LABEL is non-blank`() {
        assertTrue(ReconciliationSignal.KEY_SUBTASK_LABEL.isNotBlank())
    }

    @Test
    fun `progress keys are distinct from existing ReconciliationSignal wire keys`() {
        val existingKeys = setOf(
            ReconciliationSignal.KEY_KIND,
            ReconciliationSignal.KEY_PARTICIPANT_ID,
            ReconciliationSignal.KEY_TASK_ID,
            ReconciliationSignal.KEY_CORRELATION_ID,
            ReconciliationSignal.KEY_STATUS,
            ReconciliationSignal.KEY_SIGNAL_ID,
            ReconciliationSignal.KEY_EMITTED_AT_MS,
            ReconciliationSignal.KEY_RECONCILIATION_EPOCH
        )
        val progressKeys = setOf(
            ReconciliationSignal.KEY_CHECKPOINT_ID,
            ReconciliationSignal.KEY_STEP_INDEX,
            ReconciliationSignal.KEY_TOTAL_STEPS,
            ReconciliationSignal.KEY_SUBTASK_INDEX,
            ReconciliationSignal.KEY_SUBTASK_TOTAL,
            ReconciliationSignal.KEY_SUBTASK_STATUS,
            ReconciliationSignal.KEY_SUBTASK_LABEL
        )
        for (pk in progressKeys) {
            assertFalse(
                "Progress key '$pk' must not collide with existing wire key",
                pk in existingKeys
            )
        }
    }

}
