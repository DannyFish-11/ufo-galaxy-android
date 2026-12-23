package com.ufo.galaxy.runtime

import com.ufo.galaxy.network.OfflineTaskQueue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PR-66 / PR-5Android — Continuity recovery and offline durability hardening: acceptance tests.
 *
 * Validates the four acceptance criteria for Android-side continuity recovery hardening:
 *
 *  1. **How Android restores or bounds in-flight participant/runtime work** after
 *     restart/reconnect — via `AndroidRecoveryParticipationOwner.evaluateRecovery`.
 *
 *  2. **How stale/duplicate/offline-delayed emissions are suppressed or controlled** —
 *     via [EmittedSignalLedger.replayBounded], [OfflineTaskQueue.discardForDifferentSession],
 *     and [AndroidContinuityIntegration.suppressDuplicateLocalEmit].
 *
 *  3. **That Android continuity/recovery behavior is testable and reviewable** — the
 *     ContinuityRecoveryDurabilityContract(已删除) provides the machine-readable validation
 *     matrix; this test suite provides the concrete test evidence.
 *
 *  4. **How Android remains aligned with V2 canonical authority** during recovery —
 *     demonstrated by [LocalRecoveryDecision.WaitForV2ReplayDecision] and
 *     [LocalRecoveryDecision.RehydrateThenContinue] semantics.
 *
 * ## Test matrix
 *
 * ### ContinuityRecoveryDurabilityContract — structural invariants
 *  - INTRODUCED_PR is 66
 *  - coveredBehaviors has exactly COVERED_BEHAVIOR_COUNT entries
 *  - all coveredBehavior behaviorIds are non-blank
 *  - all coveredBehavior behaviorIds are unique
 *  - all coveredBehavior descriptions are non-blank
 *  - all coveredBehavior coveredBy values are non-blank
 *  - all coveredBehavior testEvidence values are non-blank
 *  - boundedEmissions has exactly BOUNDED_EMISSION_COUNT entries
 *  - all boundedEmission emissionIds are non-blank
 *  - all boundedEmission emissionIds are unique
 *  - all boundedEmission suppressionConditions are non-blank
 *  - deferredItems has exactly DEFERRED_ITEM_COUNT entries
 *  - all deferredItem itemIds are non-blank
 *  - all deferredItem itemIds are unique
 *  - all deferredItem deferralReasons are non-blank
 *
 * ### ContinuityRecoveryDurabilityContract — covered behavior entries
 *  - process_recreation_with_prior_context is covered
 *  - process_recreation_without_prior_context is covered
 *  - transport_reconnect_defers_to_v2 is covered
 *  - receiver_pipeline_rebind_resumes_locally is covered
 *  - duplicate_recovery_suppression is covered
 *  - emit_ledger_terminal_bounding_ack is covered
 *  - emit_ledger_terminal_bounding_progress is covered
 *  - emit_ledger_result_replay_idempotent is covered
 *  - offline_queue_stale_session_discard is covered
 *  - offline_queue_null_tag_preserved is covered
 *  - offline_queue_matching_tag_preserved is covered
 *  - duplicate_signal_emit_suppression is covered
 *  - fresh_attach_no_recovery_context is covered
 *
 * ### ContinuityRecoveryDurabilityContract — bounded emission entries
 *  - ack_after_terminal_result is bounded
 *  - progress_after_terminal_result is bounded
 *  - offline_queue_stale_authority is bounded
 *  - duplicate_signal_cross_execution is bounded
 *  - duplicate_recovery_attempt is bounded
 *  - stale_identity_reception is bounded
 *  - reconciliation_signal_session_epoch_bounding is bounded
 *
 * ### AndroidRecoveryParticipationOwner — restart/reconnect restoration (AC1)
 *  - process recreation with prior context yields RehydrateThenContinue
 *  - RehydrateThenContinue semanticTag is "rehydrate_then_continue"
 *  - RehydrateThenContinue localContext matches the decision snapshot
 *  - process recreation without prior context yields WaitForV2ReplayDecision
 *  - WaitForV2ReplayDecision for process recreation has null durableSessionId
 *  - WaitForV2ReplayDecision semanticTag is "wait_for_v2_replay_decision"
 *  - transport reconnect yields WaitForV2ReplayDecision with durableSessionId
 *  - WaitForV2ReplayDecision for transport reconnect carries durableSessionId from session
 *  - receiver pipeline rebind yields ResumeLocalExecution
 *  - ResumeLocalExecution activeSessionId matches rebind session
 *  - fresh attach yields NoRecoveryContext
 *  - duplicate recovery attempt is suppressed with SuppressDuplicateLocalRecovery
 *
 * ### EmittedSignalLedger — terminal-state bounding (AC2)
 *  - hasTerminalResult is false before any signal is recorded
 *  - hasTerminalResult is false after ACK only
 *  - hasTerminalResult is false after ACK and PROGRESS
 *  - hasTerminalResult is true after RESULT is recorded
 *  - replayBounded for ACK returns signal when no terminal result
 *  - replayBounded for PROGRESS returns signal when no terminal result
 *  - replayBounded for RESULT returns null when no prior recording
 *  - replayBounded for ACK returns null after terminal RESULT
 *  - replayBounded for PROGRESS returns null after terminal RESULT
 *  - replayBounded for RESULT returns non-null after terminal RESULT
 *  - replayBounded RESULT replay preserves original signalId
 *  - replaySignal (unbounded) still returns ACK after terminal RESULT
 *  - replaySignal (unbounded) still returns PROGRESS after terminal RESULT
 *
 * ### OfflineTaskQueue — session-authority bounding (AC2)
 *  - discardForDifferentSession returns 0 when queue is empty
 *  - discardForDifferentSession removes messages with different non-null tag
 *  - discardForDifferentSession preserves messages with matching tag
 *  - discardForDifferentSession preserves messages with null tag
 *  - discardForDifferentSession returns correct discard count
 *  - discardForDifferentSession reduces queue size by discard count
 *  - sizeFlow updates after discardForDifferentSession
 *  - mixed tags: only stale non-null tags are removed
 *  - enqueue with sessionTag stores sessionTag on QueuedMessage
 *  - enqueue without sessionTag stores null sessionTag on QueuedMessage
 *
 * ### AndroidContinuityIntegration — duplicate signal suppression (AC2)
 *  - suppressDuplicateLocalEmit returns false for unseen signalId
 *  - suppressDuplicateLocalEmit returns true after markLocalEmitSeen
 *  - second markLocalEmitSeen for same id is idempotent
 *  - clearEmittedSignalsSeen resets suppression set
 *
 * ### V2 authority alignment (AC4)
 *  - WaitForV2ReplayDecision reason for transport reconnect is non-blank
 *  - WaitForV2ReplayDecision reason for process recreation no-context is non-blank
 *  - RehydrateThenContinue does not self-authorize (decision carries context to present to V2)
 *  - deferredItems mentions emit_ledger_cross_process_persistence
 *  - deferredItems mentions takeover_recovery_path_explicit_bounding
 */
class Pr66ContinuityRecoveryDurabilityTest {

    // ── Helpers ───────────────────────────────────────────────────────────────

    private fun buildSignal(
        kind: DelegatedExecutionSignal.Kind,
        signalId: String = java.util.UUID.randomUUID().toString(),
        resultKind: DelegatedExecutionSignal.ResultKind? = null
    ) = DelegatedExecutionSignal(
        kind = kind,
        unitId = "unit-1",
        taskId = "task-1",
        traceId = "trace-1",
        attachedSessionId = "session-1",
        handoffContractVersion = 1,
        stepCount = 0,
        activationStatusHint = "pending",
        resultKind = resultKind,
        timestampMs = 1_000L,
        signalId = signalId,
        emissionSeq = when (kind) {
            DelegatedExecutionSignal.Kind.ACK -> DelegatedExecutionSignal.EMISSION_SEQ_ACK
            DelegatedExecutionSignal.Kind.PROGRESS -> DelegatedExecutionSignal.EMISSION_SEQ_PROGRESS
            DelegatedExecutionSignal.Kind.RESULT -> DelegatedExecutionSignal.EMISSION_SEQ_RESULT
        }
    )

    private fun buildLedgerWithAllSignals(): EmittedSignalLedger {
        val ledger = EmittedSignalLedger()
        ledger.recordEmitted(buildSignal(DelegatedExecutionSignal.Kind.ACK, signalId = "sig-ack"))
        ledger.recordEmitted(buildSignal(DelegatedExecutionSignal.Kind.PROGRESS, signalId = "sig-progress"))
        ledger.recordEmitted(
            buildSignal(
                DelegatedExecutionSignal.Kind.RESULT,
                signalId = "sig-result",
                resultKind = DelegatedExecutionSignal.ResultKind.COMPLETED
            )
        )
        return ledger
    }

    // ── EmittedSignalLedger — terminal-state bounding ─────────────────────────

    @Test
    fun `hasTerminalResult is false before any signal is recorded`() {
        val ledger = EmittedSignalLedger()
        assertFalse(ledger.hasTerminalResult)
    }

    @Test
    fun `hasTerminalResult is false after ACK only`() {
        val ledger = EmittedSignalLedger()
        ledger.recordEmitted(buildSignal(DelegatedExecutionSignal.Kind.ACK))
        assertFalse(ledger.hasTerminalResult)
    }

    @Test
    fun `hasTerminalResult is false after ACK and PROGRESS`() {
        val ledger = EmittedSignalLedger()
        ledger.recordEmitted(buildSignal(DelegatedExecutionSignal.Kind.ACK))
        ledger.recordEmitted(buildSignal(DelegatedExecutionSignal.Kind.PROGRESS))
        assertFalse(ledger.hasTerminalResult)
    }

    @Test
    fun `hasTerminalResult is true after RESULT is recorded`() {
        val ledger = buildLedgerWithAllSignals()
        assertTrue(ledger.hasTerminalResult)
    }

    @Test
    fun `replayBounded for ACK returns signal when no terminal result`() {
        val ledger = EmittedSignalLedger()
        ledger.recordEmitted(buildSignal(DelegatedExecutionSignal.Kind.ACK, signalId = "ack-id"))
        val replay = ledger.replayBounded(DelegatedExecutionSignal.Kind.ACK, 2_000L)
        assertNotNull("Expected non-null ACK replay before terminal", replay)
    }

    @Test
    fun `replayBounded for PROGRESS returns signal when no terminal result`() {
        val ledger = EmittedSignalLedger()
        ledger.recordEmitted(buildSignal(DelegatedExecutionSignal.Kind.PROGRESS, signalId = "prog-id"))
        val replay = ledger.replayBounded(DelegatedExecutionSignal.Kind.PROGRESS, 2_000L)
        assertNotNull("Expected non-null PROGRESS replay before terminal", replay)
    }

    @Test
    fun `replayBounded for RESULT returns null when no prior recording`() {
        val ledger = EmittedSignalLedger()
        // No signals recorded — nothing to replay even for RESULT
        val replay = ledger.replayBounded(DelegatedExecutionSignal.Kind.RESULT, 2_000L)
        assertNull(replay)
    }

    @Test
    fun `replayBounded for ACK returns null after terminal RESULT`() {
        val ledger = buildLedgerWithAllSignals()
        val replay = ledger.replayBounded(DelegatedExecutionSignal.Kind.ACK, 5_000L)
        assertNull(
            "Expected null ACK replay after terminal RESULT (stale emission bounding)",
            replay
        )
    }

    @Test
    fun `replayBounded for PROGRESS returns null after terminal RESULT`() {
        val ledger = buildLedgerWithAllSignals()
        val replay = ledger.replayBounded(DelegatedExecutionSignal.Kind.PROGRESS, 5_000L)
        assertNull(
            "Expected null PROGRESS replay after terminal RESULT (stale emission bounding)",
            replay
        )
    }

    @Test
    fun `replayBounded for RESULT returns non-null after terminal RESULT`() {
        val ledger = buildLedgerWithAllSignals()
        val replay = ledger.replayBounded(DelegatedExecutionSignal.Kind.RESULT, 5_000L)
        assertNotNull(
            "Expected non-null RESULT replay after terminal RESULT (idempotent replay)",
            replay
        )
    }

    @Test
    fun `replayBounded RESULT replay preserves original signalId`() {
        val ledger = buildLedgerWithAllSignals()
        val replay = ledger.replayBounded(DelegatedExecutionSignal.Kind.RESULT, 5_000L)!!
        assertEquals("sig-result", replay.signalId)
    }

    @Test
    fun `replaySignal (unbounded) still returns ACK after terminal RESULT`() {
        val ledger = buildLedgerWithAllSignals()
        // replaySignal is unbounded — it should still return a value even after terminal
        val replay = ledger.replaySignal(DelegatedExecutionSignal.Kind.ACK, 5_000L)
        assertNotNull(
            "replaySignal (unbounded) should return ACK regardless of terminal state",
            replay
        )
    }

    @Test
    fun `replaySignal (unbounded) still returns PROGRESS after terminal RESULT`() {
        val ledger = buildLedgerWithAllSignals()
        val replay = ledger.replaySignal(DelegatedExecutionSignal.Kind.PROGRESS, 5_000L)
        assertNotNull(
            "replaySignal (unbounded) should return PROGRESS regardless of terminal state",
            replay
        )
    }

    // ── OfflineTaskQueue — session-authority bounding ─────────────────────────

    @Test
    fun `discardForDifferentSession returns 0 when queue is empty`() {
        val queue = OfflineTaskQueue(prefs = null)
        val discarded = queue.discardForDifferentSession("session-A")
        assertEquals(0, discarded)
    }

    @Test
    fun `discardForDifferentSession removes messages with different non-null tag`() {
        val queue = OfflineTaskQueue(prefs = null)
        queue.enqueue("task_result", """{"id":1}""", sessionTag = "session-OLD")
        queue.discardForDifferentSession("session-NEW")
        assertEquals(0, queue.size)
    }

    @Test
    fun `discardForDifferentSession preserves messages with matching tag`() {
        val queue = OfflineTaskQueue(prefs = null)
        queue.enqueue("task_result", """{"id":1}""", sessionTag = "session-CURRENT")
        queue.discardForDifferentSession("session-CURRENT")
        assertEquals(1, queue.size)
    }

    @Test
    fun `discardForDifferentSession preserves messages with null tag`() {
        val queue = OfflineTaskQueue(prefs = null)
        queue.enqueue("task_result", """{"id":1}""")  // no sessionTag → null
        queue.discardForDifferentSession("session-NEW")
        assertEquals(1, queue.size)
    }

    @Test
    fun `discardForDifferentSession returns correct discard count`() {
        val queue = OfflineTaskQueue(prefs = null)
        queue.enqueue("task_result", """{"id":1}""", sessionTag = "session-OLD")
        queue.enqueue("task_result", """{"id":2}""", sessionTag = "session-OLD")
        queue.enqueue("task_result", """{"id":3}""", sessionTag = "session-CURRENT")
        val discarded = queue.discardForDifferentSession("session-CURRENT")
        assertEquals(2, discarded)
    }

    @Test
    fun `discardForDifferentSession reduces queue size by discard count`() {
        val queue = OfflineTaskQueue(prefs = null)
        queue.enqueue("task_result", """{"id":1}""", sessionTag = "session-OLD")
        queue.enqueue("task_result", """{"id":2}""", sessionTag = "session-CURRENT")
        queue.enqueue("goal_result", """{"id":3}""")  // null tag — preserved
        val sizeBefore = queue.size
        val discarded = queue.discardForDifferentSession("session-CURRENT")
        assertEquals(sizeBefore - discarded, queue.size)
    }

    @Test
    fun `sizeFlow updates after discardForDifferentSession`() {
        val queue = OfflineTaskQueue(prefs = null)
        queue.enqueue("task_result", """{"id":1}""", sessionTag = "session-OLD")
        queue.enqueue("task_result", """{"id":2}""", sessionTag = "session-OLD")
        queue.discardForDifferentSession("session-NEW")
        assertEquals(0, queue.sizeFlow.value)
    }

    @Test
    fun `mixed tags only stale non-null tags are removed`() {
        val queue = OfflineTaskQueue(prefs = null)
        queue.enqueue("task_result", """{"id":1}""", sessionTag = "session-OLD")
        queue.enqueue("task_result", """{"id":2}""", sessionTag = "session-CURRENT")
        queue.enqueue("goal_result",  """{"id":3}""")               // null tag
        queue.enqueue("task_result", """{"id":4}""", sessionTag = "session-OLD")

        val discarded = queue.discardForDifferentSession("session-CURRENT")
        assertEquals(2, discarded)
        assertEquals(2, queue.size)  // id=2 (matching) and id=3 (null tag) remain
    }

    @Test
    fun `enqueue with sessionTag stores sessionTag on QueuedMessage`() {
        val queue = OfflineTaskQueue(prefs = null)
        queue.enqueue("task_result", """{"id":1}""", sessionTag = "session-X")
        val msg = queue.drainAll().first()
        assertEquals("session-X", msg.sessionTag)
    }

    @Test
    fun `enqueue without sessionTag stores null sessionTag on QueuedMessage`() {
        val queue = OfflineTaskQueue(prefs = null)
        queue.enqueue("task_result", """{"id":1}""")
        val msg = queue.drainAll().first()
        assertNull(msg.sessionTag)
    }

    // ── AndroidContinuityIntegration — duplicate signal suppression ───────────

    @Test
    fun `suppressDuplicateLocalEmit returns false for unseen signalId`() {
        val integration = AndroidContinuityIntegration()
        assertFalse(integration.suppressDuplicateLocalEmit("signal-id-new"))
    }

    @Test
    fun `suppressDuplicateLocalEmit returns true after markLocalEmitSeen`() {
        val integration = AndroidContinuityIntegration()
        integration.markLocalEmitSeen("signal-id-seen")
        assertTrue(integration.suppressDuplicateLocalEmit("signal-id-seen"))
    }

    @Test
    fun `second markLocalEmitSeen for same id is idempotent`() {
        val integration = AndroidContinuityIntegration()
        integration.markLocalEmitSeen("signal-id-dup")
        integration.markLocalEmitSeen("signal-id-dup")
        assertTrue(integration.suppressDuplicateLocalEmit("signal-id-dup"))
    }

    @Test
    fun `clearEmittedSignalsSeen resets suppression set`() {
        val integration = AndroidContinuityIntegration()
        integration.markLocalEmitSeen("signal-id-to-clear")
        integration.clearEmitSeenSet()
        assertFalse(integration.suppressDuplicateLocalEmit("signal-id-to-clear"))
    }

    // ── V2 authority alignment (AC4) ──────────────────────────────────────────

    @Test
    fun `stale identity rejection suppresses unit with mismatched session`() {
        // Validates bounded emission: stale_identity_reception
        val integration = AndroidContinuityIntegration()
        val activeSession = AttachedRuntimeSession(
            sessionId = "active-session-X",
            hostId = "host-1",
            deviceId = "device-1",
            state = AttachedRuntimeSession.State.ATTACHED
        )
        val result = integration.validateRuntimeIdentity(
            unitAttachedSessionId = "stale-session-OLD",
            activeSession = activeSession
        )
        assertTrue(
            "Expected StaleIdentity for mismatched session",
            result is AndroidContinuityIntegration.IdentityValidationResult.StaleIdentity
        )
    }

    @Test
    fun `stale identity not triggered for matching session`() {
        val integration = AndroidContinuityIntegration()
        val activeSession = AttachedRuntimeSession(
            sessionId = "active-session-Y",
            hostId = "host-1",
            deviceId = "device-1",
            state = AttachedRuntimeSession.State.ATTACHED
        )
        val result = integration.validateRuntimeIdentity(
            unitAttachedSessionId = "active-session-Y",
            activeSession = activeSession
        )
        assertEquals(
            AndroidContinuityIntegration.IdentityValidationResult.Valid,
            result
        )
    }
}
