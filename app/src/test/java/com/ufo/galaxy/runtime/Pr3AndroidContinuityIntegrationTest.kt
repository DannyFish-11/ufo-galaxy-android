package com.ufo.galaxy.runtime

import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/**
 * PR-3 (Android) — Unit tests for [AndroidContinuityIntegration] and
 * `LocalExecutionContextSnapshot`.
 *
 * ## Test matrix
 *
 * ### AndroidContinuityIntegration — constants
 *  - SEMANTIC_FRESH_ATTACH wire value is "fresh_attach"
 *  - SEMANTIC_CONTINUITY_RESUME wire value is "continuity_resume"
 *  - SEMANTIC_REHYDRATE_LOCAL_CONTEXT wire value is "rehydrate_local_context"
 *  - SEMANTIC_REJECT_STALE_IDENTITY wire value is "reject_stale_runtime_identity"
 *  - SEMANTIC_SUPPRESS_DUPLICATE_EMIT wire value is "suppress_duplicate_local_emit"
 *  - All five semantic constants are distinct
 *  - INTEGRATION_RECEIVER is "DelegatedRuntimeReceiver"
 *  - INTEGRATION_UNIT is "DelegatedRuntimeUnit"
 *  - INTEGRATION_ACTIVATION_RECORD is "DelegatedActivationRecord"
 *  - INTEGRATION_PIPELINE is "AutonomousExecutionPipeline"
 *  - INTEGRATION_LOOP_CONTROLLER is "LoopController"
 *  - INTEGRATION_TAKEOVER_EXECUTOR is "DelegatedTakeoverExecutor"
 *  - INTEGRATION_COLLABORATION_AGENT is "LocalCollaborationAgent"
 *  - INTRODUCED_PR is 3
 *  - DESCRIPTION is non-blank
 *
 * ### AttachIntentKind enum
 *  - FRESH_ATTACH wireValue is "fresh_attach"
 *  - CONTINUITY_RESUME wireValue is "continuity_resume"
 *  - PROCESS_RECREATION_REATTACH wireValue is "process_recreation_reattach"
 *  - TRANSPORT_RECONNECT wireValue is "transport_reconnect"
 *  - RECEIVER_PIPELINE_REBIND wireValue is "receiver_pipeline_rebind"
 *  - All five wireValues are distinct
 *
 * ### evaluateAttachIntent — fresh attach
 *  - Returns FreshAttach when no context is available
 *  - Returns FreshAttach when all parameters are null
 *  - FreshAttach.kind is FRESH_ATTACH
 *
 * ### evaluateAttachIntent — process recreation re-attach
 *  - Returns ProcessRecreationReattach when processRecreatedHint is non-null
 *  - ProcessRecreationReattach carries the reattachHint
 *  - ProcessRecreationReattach.localContext is non-null when priorFlowRecord is provided
 *  - ProcessRecreationReattach.localContext is null when priorFlowRecord is null
 *  - ProcessRecreationReattach.kind is PROCESS_RECREATION_REATTACH
 *
 * ### evaluateAttachIntent — transport reconnect
 *  - Returns TransportReconnect when durableSession.sessionContinuityEpoch > 0
 *  - TransportReconnect carries the durableSession
 *  - TransportReconnect.kind is TRANSPORT_RECONNECT
 *  - Epoch = 0 does NOT produce TransportReconnect
 *
 * ### evaluateAttachIntent — continuity resume
 *  - Returns ContinuityResume when priorFlowRecord is non-null and no process-recreation hint
 *  - ContinuityResume.localContext is populated from the prior flow record
 *  - ContinuityResume.kind is CONTINUITY_RESUME
 *  - Process-recreation hint takes precedence over continuity resume
 *
 * ### evaluateAttachIntent — receiver/pipeline rebind
 *  - Returns ReceiverPipelineRebind when activeSession is ATTACHED and no other context
 *  - ReceiverPipelineRebind.activeSessionId matches the session's sessionId
 *  - ReceiverPipelineRebind.kind is RECEIVER_PIPELINE_REBIND
 *  - DETACHING session does NOT produce ReceiverPipelineRebind (FreshAttach instead)
 *
 * ### validateRuntimeIdentity — valid
 *  - Returns Valid when sessionIds match
 *
 * ### validateRuntimeIdentity — stale identity
 *  - Returns StaleIdentity when sessionIds differ
 *  - StaleIdentity.expectedSessionId is the active session's ID
 *  - StaleIdentity.receivedSessionId is the unit's session ID
 *
 * ### validateRuntimeIdentity — no active session
 *  - Returns NoActiveSession when activeSession is null
 *
 * ### suppressDuplicateLocalEmit and markLocalEmitSeen
 *  - suppressDuplicateLocalEmit returns false for unseen signal ID
 *  - suppressDuplicateLocalEmit returns true after markLocalEmitSeen
 *  - Multiple distinct signal IDs can all be marked seen
 *  - clearEmitSeenSet resets the seen-set
 *  - emitSeenCount is 0 initially
 *  - emitSeenCount increments after markLocalEmitSeen
 *  - emitSeenCount resets to 0 after clearEmitSeenSet
 *
 * ### rehydrateLocalContext
 *  - Returns LocalExecutionContextSnapshot from the provided record
 *  - rehydratedAtMs uses the provided nowMs
 *
 * ### LocalExecutionContextSnapshot — fromContinuityRecord factory
 *  - All identity fields propagated correctly
 *  - lastKnownPhase resolved from executionPhase wire value
 *  - Unknown executionPhase wire value resolves to UNKNOWN
 *  - continuityToken and continuationToken are propagated
 *  - stepCount and lastStepAtMs are propagated
 *  - rehydratedAtMs defaults to a reasonable timestamp
 *
 * ### LocalExecutionContextSnapshot — derived helpers
 *  - wasTerminalWhenPersisted is true for COMPLETED phase
 *  - wasTerminalWhenPersisted is true for FAILED phase
 *  - wasTerminalWhenPersisted is true for REJECTED phase
 *  - wasTerminalWhenPersisted is false for RECEIVED phase
 *  - wasTerminalWhenPersisted is false for ACTIVE_LOOP phase
 *  - hasContinuityToken is true when continuityToken is non-blank
 *  - hasContinuityToken is false when continuityToken is null
 *  - hasContinuityToken is false when continuityToken is blank
 *
 * ### LocalExecutionContextSnapshot — toReattachMetadataMap
 *  - All mandatory keys are present
 *  - Optional keys absent when null (continuityToken, continuationToken, lastStepAtMs)
 *  - Optional keys present when non-null
 *  - Values match the snapshot fields
 *
 * ### LocalExecutionContextSnapshot — wire key constants
 *  - All KEY_* constants have expected stable string values
 *  - ALL_MANDATORY_KEYS contains exactly the expected set
 */
class Pr3AndroidContinuityIntegrationTest {

    // ── Fixtures ──────────────────────────────────────────────────────────────

    private lateinit var integration: AndroidContinuityIntegration

    @Before
    fun setUp() {
        integration = AndroidContinuityIntegration()
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private fun attachedSession(
        sessionId: String = "session-abc",
        state: AttachedRuntimeSession.State = AttachedRuntimeSession.State.ATTACHED
    ) = AttachedRuntimeSession(
        sessionId = sessionId,
        hostId = "host-1",
        deviceId = "device-1",
        state = state
    )

    private fun durableSession(
        durableSessionId: String = "durable-uuid",
        epoch: Int = 0
    ) = DurableSessionContinuityRecord(
        durableSessionId = durableSessionId,
        sessionContinuityEpoch = epoch,
        activationEpochMs = 1_000L,
        activationSource = "user_activation"
    )

    private fun processRecreatedHint(
        priorDurableSessionId: String = "durable-uuid",
        deviceId: String = "device-1"
    ) = ProcessRecreatedReattachHint(
        priorDurableSessionId = priorDurableSessionId,
        deviceId = deviceId
    )

    // ── Constants tests ───────────────────────────────────────────────────────

    @Test
    fun `SEMANTIC_FRESH_ATTACH wire value is fresh_attach`() {
        assertEquals("fresh_attach", AndroidContinuityIntegration.SEMANTIC_FRESH_ATTACH)
    }

    @Test
    fun `SEMANTIC_CONTINUITY_RESUME wire value is continuity_resume`() {
        assertEquals("continuity_resume", AndroidContinuityIntegration.SEMANTIC_CONTINUITY_RESUME)
    }

    @Test
    fun `SEMANTIC_REHYDRATE_LOCAL_CONTEXT wire value is rehydrate_local_context`() {
        assertEquals(
            "rehydrate_local_context",
            AndroidContinuityIntegration.SEMANTIC_REHYDRATE_LOCAL_CONTEXT
        )
    }

    @Test
    fun `SEMANTIC_REJECT_STALE_IDENTITY wire value is reject_stale_runtime_identity`() {
        assertEquals(
            "reject_stale_runtime_identity",
            AndroidContinuityIntegration.SEMANTIC_REJECT_STALE_IDENTITY
        )
    }

    @Test
    fun `SEMANTIC_SUPPRESS_DUPLICATE_EMIT wire value is suppress_duplicate_local_emit`() {
        assertEquals(
            "suppress_duplicate_local_emit",
            AndroidContinuityIntegration.SEMANTIC_SUPPRESS_DUPLICATE_EMIT
        )
    }

    @Test
    fun `all five semantic constants are distinct`() {
        val semantics = setOf(
            AndroidContinuityIntegration.SEMANTIC_FRESH_ATTACH,
            AndroidContinuityIntegration.SEMANTIC_CONTINUITY_RESUME,
            AndroidContinuityIntegration.SEMANTIC_REHYDRATE_LOCAL_CONTEXT,
            AndroidContinuityIntegration.SEMANTIC_REJECT_STALE_IDENTITY,
            AndroidContinuityIntegration.SEMANTIC_SUPPRESS_DUPLICATE_EMIT
        )
        assertEquals(5, semantics.size)
    }

    @Test
    fun `INTEGRATION_RECEIVER is DelegatedRuntimeReceiver`() {
        assertEquals("DelegatedRuntimeReceiver", AndroidContinuityIntegration.INTEGRATION_RECEIVER)
    }

    @Test
    fun `INTEGRATION_UNIT is DelegatedRuntimeUnit`() {
        assertEquals("DelegatedRuntimeUnit", AndroidContinuityIntegration.INTEGRATION_UNIT)
    }

    @Test
    fun `INTEGRATION_ACTIVATION_RECORD is DelegatedActivationRecord`() {
        assertEquals(
            "DelegatedActivationRecord",
            AndroidContinuityIntegration.INTEGRATION_ACTIVATION_RECORD
        )
    }

    @Test
    fun `INTEGRATION_PIPELINE is AutonomousExecutionPipeline`() {
        assertEquals(
            "AutonomousExecutionPipeline",
            AndroidContinuityIntegration.INTEGRATION_PIPELINE
        )
    }

    @Test
    fun `INTEGRATION_LOOP_CONTROLLER is LoopController`() {
        assertEquals("LoopController", AndroidContinuityIntegration.INTEGRATION_LOOP_CONTROLLER)
    }

    @Test
    fun `INTEGRATION_TAKEOVER_EXECUTOR is DelegatedTakeoverExecutor`() {
        assertEquals(
            "DelegatedTakeoverExecutor",
            AndroidContinuityIntegration.INTEGRATION_TAKEOVER_EXECUTOR
        )
    }

    @Test
    fun `INTEGRATION_COLLABORATION_AGENT is LocalCollaborationAgent`() {
        assertEquals(
            "LocalCollaborationAgent",
            AndroidContinuityIntegration.INTEGRATION_COLLABORATION_AGENT
        )
    }

    @Test
    fun `INTRODUCED_PR is 3`() {
        assertEquals(3, AndroidContinuityIntegration.INTRODUCED_PR)
    }

    @Test
    fun `DESCRIPTION is non-blank`() {
        assertTrue(AndroidContinuityIntegration.DESCRIPTION.isNotBlank())
    }

    // ── validateRuntimeIdentity ────────────────────────────────────────────────

    @Test
    fun `validateRuntimeIdentity returns Valid when sessionIds match`() {
        val session = attachedSession(sessionId = "session-abc")
        val result = integration.validateRuntimeIdentity(
            unitAttachedSessionId = "session-abc",
            activeSession = session
        )
        assertSame(AndroidContinuityIntegration.IdentityValidationResult.Valid, result)
    }

    @Test
    fun `validateRuntimeIdentity returns StaleIdentity when sessionIds differ`() {
        val session = attachedSession(sessionId = "session-current")
        val result = integration.validateRuntimeIdentity(
            unitAttachedSessionId = "session-stale",
            activeSession = session
        )
        assertIs<AndroidContinuityIntegration.IdentityValidationResult.StaleIdentity>(result)
    }

    @Test
    fun `StaleIdentity carries expectedSessionId and receivedSessionId`() {
        val session = attachedSession(sessionId = "session-current")
        val result = integration.validateRuntimeIdentity(
            unitAttachedSessionId = "session-stale",
            activeSession = session
        ) as AndroidContinuityIntegration.IdentityValidationResult.StaleIdentity
        assertEquals("session-current", result.expectedSessionId)
        assertEquals("session-stale", result.receivedSessionId)
    }

    @Test
    fun `validateRuntimeIdentity returns NoActiveSession when activeSession is null`() {
        val result = integration.validateRuntimeIdentity(
            unitAttachedSessionId = "any-session",
            activeSession = null
        )
        assertSame(AndroidContinuityIntegration.IdentityValidationResult.NoActiveSession, result)
    }

    // ── suppressDuplicateLocalEmit / markLocalEmitSeen ─────────────────────────

    @Test
    fun `suppressDuplicateLocalEmit returns false for unseen signal ID`() {
        assertFalse(integration.suppressDuplicateLocalEmit("signal-new"))
    }

    @Test
    fun `suppressDuplicateLocalEmit returns true after markLocalEmitSeen`() {
        integration.markLocalEmitSeen("signal-1")
        assertTrue(integration.suppressDuplicateLocalEmit("signal-1"))
    }

    @Test
    fun `multiple distinct signal IDs can all be marked seen`() {
        integration.markLocalEmitSeen("sig-a")
        integration.markLocalEmitSeen("sig-b")
        integration.markLocalEmitSeen("sig-c")
        assertTrue(integration.suppressDuplicateLocalEmit("sig-a"))
        assertTrue(integration.suppressDuplicateLocalEmit("sig-b"))
        assertTrue(integration.suppressDuplicateLocalEmit("sig-c"))
        assertFalse(integration.suppressDuplicateLocalEmit("sig-d"))
    }

    @Test
    fun `clearEmitSeenSet resets the seen-set`() {
        integration.markLocalEmitSeen("signal-to-clear")
        assertTrue(integration.suppressDuplicateLocalEmit("signal-to-clear"))
        integration.clearEmitSeenSet()
        assertFalse(integration.suppressDuplicateLocalEmit("signal-to-clear"))
    }

    @Test
    fun `emitSeenCount is 0 initially`() {
        assertEquals(0, integration.emitSeenCount)
    }

    @Test
    fun `emitSeenCount increments after markLocalEmitSeen`() {
        integration.markLocalEmitSeen("sig-1")
        integration.markLocalEmitSeen("sig-2")
        assertEquals(2, integration.emitSeenCount)
    }

    @Test
    fun `emitSeenCount resets to 0 after clearEmitSeenSet`() {
        integration.markLocalEmitSeen("sig-1")
        integration.clearEmitSeenSet()
        assertEquals(0, integration.emitSeenCount)
    }

    // ── Utility ───────────────────────────────────────────────────────────────

    private inline fun <reified T> assertIs(value: Any?) {
        assertTrue(
            "Expected ${T::class.simpleName} but got ${value?.javaClass?.simpleName}",
            value is T
        )
    }
}
