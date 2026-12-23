package com.ufo.galaxy.runtime

import com.ufo.galaxy.history.SessionHistorySummary
import com.ufo.galaxy.observability.GalaxyLogger
import com.ufo.galaxy.trace.LocalLoopTrace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * 对仍在使用的 [GalaxyLogger]、[AttachedRuntimeSession]、[DelegatedExecutionSignal]、[DelegatedActivationRecord]、[LocalLoopTrace]、[SessionHistorySummary] 的检查。
 *
 * 原来这里还测一批只有测试在用、从没进过安装包的契约类，它们已随代码删除。
 */
class Pr3CanonicalSessionAxisTest {

    // ── GalaxyLogger.TAG_SESSION_AXIS ─────────────────────────────────────────

    @Test
    fun `TAG_SESSION_AXIS value is GALAXY -SESSION -AXIS`() {
        assertEquals("GALAXY:SESSION:AXIS", GalaxyLogger.TAG_SESSION_AXIS)
    }

    @Test
    fun `TAG_SESSION_AXIS is distinct from TAG_RECONNECT_RECOVERY`() {
        assertFalse(GalaxyLogger.TAG_SESSION_AXIS == GalaxyLogger.TAG_RECONNECT_RECOVERY)
    }

    @Test
    fun `TAG_SESSION_AXIS is distinct from TAG_STAGED_MESH`() {
        assertFalse(GalaxyLogger.TAG_SESSION_AXIS == GalaxyLogger.TAG_STAGED_MESH)
    }

    @Test
    fun `TAG_SESSION_AXIS is distinct from TAG_ROLLOUT_CONTROL`() {
        assertFalse(GalaxyLogger.TAG_SESSION_AXIS == GalaxyLogger.TAG_ROLLOUT_CONTROL)
    }

    @Test
    fun `TAG_SESSION_AXIS is distinct from TAG_KILL_SWITCH`() {
        assertFalse(GalaxyLogger.TAG_SESSION_AXIS == GalaxyLogger.TAG_KILL_SWITCH)
    }

    // ── Cross-layer consistency ───────────────────────────────────────────────

    @Test
    fun `AttachedRuntimeSession runtimeAttachmentSessionId alias equals sessionId`() {
        val session = AttachedRuntimeSession.create(hostId = "host-1", deviceId = "device-1")
        assertEquals(session.sessionId, session.runtimeAttachmentSessionId)
    }

    @Test
    fun `DelegatedExecutionSignal delegationTransferSessionId alias equals attachedSessionId`() {
        val signal = DelegatedExecutionSignal(
            kind = DelegatedExecutionSignal.Kind.ACK,
            unitId = "u-1",
            taskId = "t-1",
            traceId = "tr-1",
            attachedSessionId = "attached-session-99",
            handoffContractVersion = 1,
            stepCount = 0,
            activationStatusHint = DelegatedActivationRecord.ActivationStatus.PENDING.wireValue,
            resultKind = null,
            timestampMs = 1L,
            signalId = "sig-1",
            emissionSeq = DelegatedExecutionSignal.EMISSION_SEQ_ACK
        )
        assertEquals(signal.attachedSessionId, signal.delegationTransferSessionId)
        assertEquals("attached-session-99", signal.delegationTransferSessionId)
    }

    @Test
    fun `LocalLoopTrace conversationSessionId alias equals sessionId`() {
        val trace = LocalLoopTrace(
            sessionId = "conv-session-42",
            originalGoal = "test goal"
        )
        assertEquals(trace.sessionId, trace.conversationSessionId)
        assertEquals("conv-session-42", trace.conversationSessionId)
    }

    @Test
    fun `SessionHistorySummary conversationSessionId alias equals sessionId`() {
        val summary = SessionHistorySummary(
            sessionId = "hist-session-7",
            originalGoal = "goal",
            startTimeMs = 1_000L,
            endTimeMs = 2_000L,
            durationMs = 1_000L,
            stepCount = 3,
            status = "success",
            stopReason = null,
            error = null,
            planCount = 1,
            actionCount = 3
        )
        assertEquals(summary.sessionId, summary.conversationSessionId)
        assertEquals("hist-session-7", summary.conversationSessionId)
    }

}
