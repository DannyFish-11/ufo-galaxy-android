package com.ufo.galaxy.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PR-53 — Android Lifecycle, Recovery, and Hybrid-Participant Hardening.
 *
 * Acceptance and regression test suite for all three PR-53 surfaces:
 *
 *  1. AppLifecycleParticipantBoundary(已删除) — canonical mapping from Android app lifecycle events
 *     to participant state effects, session continuity behavior, and recovery ownership.
 *
 *  2. [HybridParticipantCapabilityBoundary] — hybrid/distributed capability maturity registry
 *     (FULLY_WIRED vs CONTRACT_FIRST), no-silent-degrade rule, wire-tag constants.
 *
 *  3. ParticipantRecoveryReadinessSnapshot(已删除) — durability tier and V2-resync requirement
 *     registry for all runtime-critical local state fields.
 *
 *  4. StabilizationBaseline(已删除) — three PR-53 entries registered as CANONICAL_STABLE.
 *
 * ## Test matrix
 *
 * ### AppLifecycleParticipantBoundary — AppLifecycleEvent enum
 *  - FOREGROUND wireValue is "foreground"
 *  - BACKGROUND wireValue is "background"
 *  - BACKGROUND_KILL wireValue is "background_kill"
 *  - CONFIGURATION_CHANGE wireValue is "configuration_change"
 *  - MEMORY_PRESSURE wireValue is "memory_pressure"
 *  - PROCESS_RECREATION wireValue is "process_recreation"
 *  - ALL_WIRE_VALUES has exactly six entries
 *  - all six wireValues are distinct
 *  - fromValue returns correct enum for each wire value
 *  - fromValue returns null for unknown wire value
 *  - fromValue returns null for null input
 *
 * ### AppLifecycleParticipantBoundary — ParticipantStateEffect enum
 *  - NO_CHANGE wireValue is "no_change"
 *  - READINESS_REDUCED wireValue is "readiness_reduced"
 *  - SESSION_DETACHED wireValue is "session_detached"
 *  - SESSION_TERMINATED wireValue is "session_terminated"
 *  - EXECUTION_PAUSED wireValue is "execution_paused"
 *
 * ### AppLifecycleParticipantBoundary — SessionContinuityBehavior enum
 *  - DURABLE_SESSION_PRESERVED wireValue is "durable_session_preserved"
 *  - DURABLE_SESSION_ENDED wireValue is "durable_session_ended"
 *  - RECONNECT_DEPENDENT wireValue is "reconnect_dependent"
 *
 * ### AppLifecycleParticipantBoundary — boundary registry
 *  - ENTRY_COUNT is 6
 *  - all six AppLifecycleEvent values have exactly one entry
 *  - boundaryFor returns non-null for every AppLifecycleEvent
 *
 * ### AppLifecycleParticipantBoundary — FOREGROUND boundary semantics
 *  - FOREGROUND participantStateEffect is NO_CHANGE
 *  - FOREGROUND sessionContinuityBehavior is DURABLE_SESSION_PRESERVED
 *  - FOREGROUND androidCanRecoverLocally is true
 *  - FOREGROUND requiresV2Resync is false
 *
 * ### AppLifecycleParticipantBoundary — BACKGROUND boundary semantics
 *  - BACKGROUND participantStateEffect is NO_CHANGE
 *  - BACKGROUND sessionContinuityBehavior is DURABLE_SESSION_PRESERVED
 *  - BACKGROUND androidCanRecoverLocally is true
 *  - BACKGROUND requiresV2Resync is false
 *
 * ### AppLifecycleParticipantBoundary — BACKGROUND_KILL boundary semantics
 *  - BACKGROUND_KILL participantStateEffect is SESSION_TERMINATED
 *  - BACKGROUND_KILL sessionContinuityBehavior is DURABLE_SESSION_ENDED
 *  - BACKGROUND_KILL androidCanRecoverLocally is false
 *  - BACKGROUND_KILL requiresV2Resync is true
 *
 * ### AppLifecycleParticipantBoundary — CONFIGURATION_CHANGE boundary semantics
 *  - CONFIGURATION_CHANGE participantStateEffect is NO_CHANGE
 *  - CONFIGURATION_CHANGE sessionContinuityBehavior is DURABLE_SESSION_PRESERVED
 *  - CONFIGURATION_CHANGE androidCanRecoverLocally is true
 *  - CONFIGURATION_CHANGE requiresV2Resync is false
 *
 * ### AppLifecycleParticipantBoundary — MEMORY_PRESSURE boundary semantics
 *  - MEMORY_PRESSURE participantStateEffect is EXECUTION_PAUSED
 *  - MEMORY_PRESSURE sessionContinuityBehavior is RECONNECT_DEPENDENT
 *  - MEMORY_PRESSURE androidCanRecoverLocally is false
 *  - MEMORY_PRESSURE requiresV2Resync is true
 *
 * ### AppLifecycleParticipantBoundary — PROCESS_RECREATION boundary semantics
 *  - PROCESS_RECREATION participantStateEffect is SESSION_TERMINATED
 *  - PROCESS_RECREATION sessionContinuityBehavior is DURABLE_SESSION_ENDED
 *  - PROCESS_RECREATION androidCanRecoverLocally is false
 *  - PROCESS_RECREATION requiresV2Resync is true
 *
 * ### AppLifecycleParticipantBoundary — query helpers
 *  - locallyRecoverableEvents contains FOREGROUND, BACKGROUND, CONFIGURATION_CHANGE
 *  - locallyRecoverableEvents does not contain BACKGROUND_KILL, MEMORY_PRESSURE, PROCESS_RECREATION
 *  - v2ResyncRequiredEvents contains BACKGROUND_KILL, MEMORY_PRESSURE, PROCESS_RECREATION
 *  - v2ResyncRequiredEvents does not contain FOREGROUND, BACKGROUND, CONFIGURATION_CHANGE
 *  - sessionTerminatingEvents contains BACKGROUND_KILL, PROCESS_RECREATION
 *  - sessionTerminatingEvents does not contain FOREGROUND, BACKGROUND, CONFIGURATION_CHANGE, MEMORY_PRESSURE
 *
 * ### AppLifecycleParticipantBoundary — wire-key constants
 *  - KEY_APP_LIFECYCLE_EVENT is "app_lifecycle_event"
 *  - KEY_PARTICIPANT_STATE_EFFECT is "participant_state_effect"
 *  - KEY_SESSION_CONTINUITY_BEHAVIOR is "session_continuity_behavior"
 *  - KEY_ANDROID_CAN_RECOVER_LOCALLY is "android_can_recover_locally"
 *  - KEY_REQUIRES_V2_RESYNC is "requires_v2_resync"
 *  - all five wire-key constants are distinct
 *
 * ### HybridParticipantCapabilityBoundary — HybridCapability enum
 *  - STAGED_MESH_EXECUTION wireValue is "staged_mesh_execution"
 *  - HYBRID_EXECUTE wireValue is "hybrid_execute"
 *  - RAG_QUERY wireValue is "rag_query"
 *  - CODE_EXECUTE wireValue is "code_execute"
 *  - BARRIER_PARTICIPATION wireValue is "barrier_participation"
 *  - FORMATION_REBALANCE wireValue is "formation_rebalance"
 *  - ALL_WIRE_VALUES has exactly six entries
 *  - all six wireValues are distinct
 *  - fromValue returns correct enum for each wire value
 *  - fromValue returns null for unknown wire value
 *  - fromValue returns null for null input
 *
 * ### HybridParticipantCapabilityBoundary — CapabilityMaturity enum
 *  - FULLY_WIRED wireValue is "fully_wired"
 *  - CONTRACT_FIRST wireValue is "contract_first"
 *
 * ### HybridParticipantCapabilityBoundary — capability boundary registry
 *  - ENTRY_COUNT is 6
 *  - all six HybridCapability values have exactly one entry
 *  - boundaryFor returns non-null for every HybridCapability
 *
 * ### HybridParticipantCapabilityBoundary — FULLY_WIRED capabilities
 *  - STAGED_MESH_EXECUTION is FULLY_WIRED
 *  - BARRIER_PARTICIPATION is FULLY_WIRED
 *  - FORMATION_REBALANCE is FULLY_WIRED
 *  - fullyWiredCapabilities contains exactly STAGED_MESH_EXECUTION, BARRIER_PARTICIPATION, FORMATION_REBALANCE
 *
 * ### HybridParticipantCapabilityBoundary — CONTRACT_FIRST capabilities
 *  - HYBRID_EXECUTE is CONTRACT_FIRST
 *  - RAG_QUERY is CONTRACT_FIRST
 *  - CODE_EXECUTE is CONTRACT_FIRST
 *  - contractFirstCapabilities contains exactly HYBRID_EXECUTE, RAG_QUERY, CODE_EXECUTE
 *
 * ### HybridParticipantCapabilityBoundary — no-silent-degrade: CONTRACT_FIRST response contracts
 *  - all CONTRACT_FIRST capabilities have non-blank responseContract referencing RESULT_CAPABILITY_MATURITY_TAG
 *  - all CONTRACT_FIRST capabilities have non-blank responseContract referencing RESULT_MATURITY_CONTRACT_FIRST
 *  - all CONTRACT_FIRST capabilities have non-blank rationale
 *
 * ### HybridParticipantCapabilityBoundary — wire-tag constants
 *  - RESULT_CAPABILITY_MATURITY_TAG is "capability_maturity"
 *  - RESULT_MATURITY_CONTRACT_FIRST is "contract_first"
 *  - RESULT_MATURITY_FULLY_WIRED is "fully_wired"
 *  - REASON_HYBRID_EXECUTOR_NOT_IMPLEMENTED is "hybrid_executor_not_implemented"
 *  - REASON_RAG_PIPELINE_NOT_IMPLEMENTED is "rag_pipeline_not_implemented"
 *  - REASON_SANDBOX_NOT_IMPLEMENTED is "sandbox_not_implemented"
 *  - RESULT_MATURITY_CONTRACT_FIRST is distinct from RESULT_MATURITY_FULLY_WIRED
 *  - RESULT_CAPABILITY_MATURITY_TAG matches CapabilityMaturity.CONTRACT_FIRST.wireValue for contract-first values
 *
 * ### ParticipantRecoveryReadinessSnapshot — DurabilityTier enum
 *  - DURABLE_IN_MEMORY wireValue is "durable_in_memory"
 *  - SETTINGS_PERSISTED wireValue is "settings_persisted"
 *  - EPHEMERAL wireValue is "ephemeral"
 *  - V2_CANONICAL wireValue is "v2_canonical"
 *  - all four wireValues are distinct
 *
 * ### ParticipantRecoveryReadinessSnapshot — field registry
 *  - fieldCount matches fields list size
 *  - all fieldIds are distinct
 *  - fieldFor returns correct entry for each known fieldId
 *  - fieldFor returns null for unknown fieldId
 *
 * ### ParticipantRecoveryReadinessSnapshot — cross_device_enabled_flag semantics
 *  - cross_device_enabled_flag durabilityTier is SETTINGS_PERSISTED
 *  - cross_device_enabled_flag survivesProcessKill is true
 *  - cross_device_enabled_flag survivesWsReconnect is true
 *  - cross_device_enabled_flag requiresV2ResyncAfterProcessKill is false
 *  - cross_device_enabled_flag requiresV2ResyncAfterWsReconnect is false
 *
 * ### ParticipantRecoveryReadinessSnapshot — durable_session_id semantics
 *  - durable_session_id durabilityTier is DURABLE_IN_MEMORY
 *  - durable_session_id survivesProcessKill is false
 *  - durable_session_id survivesWsReconnect is true
 *  - durable_session_id requiresV2ResyncAfterProcessKill is true
 *  - durable_session_id requiresV2ResyncAfterWsReconnect is false
 *
 * ### ParticipantRecoveryReadinessSnapshot — active_task_state semantics
 *  - active_task_state durabilityTier is EPHEMERAL
 *  - active_task_state survivesProcessKill is false
 *  - active_task_state survivesWsReconnect is false
 *  - active_task_state requiresV2ResyncAfterProcessKill is true
 *  - active_task_state requiresV2ResyncAfterWsReconnect is true
 *
 * ### ParticipantRecoveryReadinessSnapshot — global_session_assignment semantics
 *  - global_session_assignment durabilityTier is V2_CANONICAL
 *  - global_session_assignment survivesProcessKill is false
 *  - global_session_assignment requiresV2ResyncAfterProcessKill is true
 *  - global_session_assignment requiresV2ResyncAfterWsReconnect is true
 *
 * ### ParticipantRecoveryReadinessSnapshot — query helpers
 *  - locallyRecoverableAfterWsReconnect contains cross_device_enabled_flag
 *  - locallyRecoverableAfterWsReconnect contains durable_session_id
 *  - locallyRecoverableAfterWsReconnect does not contain active_task_state
 *  - locallyRecoverableAfterWsReconnect does not contain global_session_assignment
 *  - requiresV2ResyncAfterProcessKillList contains durable_session_id
 *  - requiresV2ResyncAfterProcessKillList contains active_task_state
 *  - requiresV2ResyncAfterProcessKillList does not contain cross_device_enabled_flag
 *  - requiresV2ResyncAfterWsReconnectList contains active_task_state
 *  - requiresV2ResyncAfterWsReconnectList contains global_session_assignment
 *  - settingsPersistedFields contains exactly cross_device_enabled_flag
 *  - v2CanonicalFields contains global_session_assignment and barrier_merge_tracking
 *
 * ### ParticipantRecoveryReadinessSnapshot — wire-key constants
 *  - KEY_FIELD_ID is "recovery_field_id"
 *  - KEY_DURABILITY_TIER is "recovery_durability_tier"
 *  - KEY_REQUIRES_V2_RESYNC is "requires_v2_resync"
 *  - KEY_SURVIVES_PROCESS_KILL is "survives_process_kill"
 *  - KEY_SURVIVES_WS_RECONNECT is "survives_ws_reconnect"
 *  - all five wire-key constants are distinct
 *
 * ### StabilizationBaseline — PR-53 entries
 *  - exactly three entries with introducedPr == 53
 *  - app-lifecycle-participant-boundary is CANONICAL_STABLE with EXTEND guidance
 *  - hybrid-participant-capability-boundary is CANONICAL_STABLE with EXTEND guidance
 *  - participant-recovery-readiness-snapshot is CANONICAL_STABLE with EXTEND guidance
 *  - all PR-53 entries have non-blank rationale
 *  - all PR-53 entries reference com.ufo.galaxy packagePath
 *  - INTRODUCED_PR constants on all three surfaces equal 53
 */
class Pr53AndroidLifecycleRecoveryHybridHardeningTest {

    // ── AppLifecycleParticipantBoundary — AppLifecycleEvent enum ──────────────

    // ── AppLifecycleParticipantBoundary — ParticipantStateEffect enum ─────────

    // ── AppLifecycleParticipantBoundary — SessionContinuityBehavior enum ──────

    // ── AppLifecycleParticipantBoundary — boundary registry ───────────────────

    // ── AppLifecycleParticipantBoundary — FOREGROUND semantics ────────────────

    // ── AppLifecycleParticipantBoundary — BACKGROUND semantics ────────────────

    // ── AppLifecycleParticipantBoundary — BACKGROUND_KILL semantics ───────────

    // ── AppLifecycleParticipantBoundary — CONFIGURATION_CHANGE semantics ──────

    // ── AppLifecycleParticipantBoundary — MEMORY_PRESSURE semantics ───────────

    // ── AppLifecycleParticipantBoundary — PROCESS_RECREATION semantics ────────

    // ── AppLifecycleParticipantBoundary — query helpers ───────────────────────

    // ── AppLifecycleParticipantBoundary — wire-key constants ──────────────────

    // ── HybridParticipantCapabilityBoundary — HybridCapability enum ───────────

    @Test
    fun `STAGED_MESH_EXECUTION wireValue is staged_mesh_execution`() {
        assertEquals("staged_mesh_execution", HybridParticipantCapabilityBoundary.HybridCapability.STAGED_MESH_EXECUTION.wireValue)
    }

    @Test
    fun `HYBRID_EXECUTE wireValue is hybrid_execute`() {
        assertEquals("hybrid_execute", HybridParticipantCapabilityBoundary.HybridCapability.HYBRID_EXECUTE.wireValue)
    }

    @Test
    fun `RAG_QUERY wireValue is rag_query`() {
        assertEquals("rag_query", HybridParticipantCapabilityBoundary.HybridCapability.RAG_QUERY.wireValue)
    }

    @Test
    fun `CODE_EXECUTE wireValue is code_execute`() {
        assertEquals("code_execute", HybridParticipantCapabilityBoundary.HybridCapability.CODE_EXECUTE.wireValue)
    }

    @Test
    fun `BARRIER_PARTICIPATION wireValue is barrier_participation`() {
        assertEquals("barrier_participation", HybridParticipantCapabilityBoundary.HybridCapability.BARRIER_PARTICIPATION.wireValue)
    }

    @Test
    fun `FORMATION_REBALANCE wireValue is formation_rebalance`() {
        assertEquals("formation_rebalance", HybridParticipantCapabilityBoundary.HybridCapability.FORMATION_REBALANCE.wireValue)
    }

    @Test
    fun `HybridCapability ALL_WIRE_VALUES has exactly six entries`() {
        assertEquals(6, HybridParticipantCapabilityBoundary.HybridCapability.ALL_WIRE_VALUES.size)
    }

    @Test
    fun `all six HybridCapability wireValues are distinct`() {
        val values = HybridParticipantCapabilityBoundary.HybridCapability.entries.map { it.wireValue }
        assertEquals(values.size, values.toSet().size)
    }

    @Test
    fun `HybridCapability fromValue returns correct enum for each wire value`() {
        HybridParticipantCapabilityBoundary.HybridCapability.entries.forEach { cap ->
            assertEquals(cap, HybridParticipantCapabilityBoundary.HybridCapability.fromValue(cap.wireValue))
        }
    }

    @Test
    fun `HybridCapability fromValue returns null for unknown wire value`() {
        assertNull(HybridParticipantCapabilityBoundary.HybridCapability.fromValue("unknown_capability"))
    }

    @Test
    fun `HybridCapability fromValue returns null for null input`() {
        assertNull(HybridParticipantCapabilityBoundary.HybridCapability.fromValue(null))
    }

    // ── HybridParticipantCapabilityBoundary — CapabilityMaturity enum ─────────

    @Test
    fun `FULLY_WIRED wireValue is fully_wired`() {
        assertEquals("fully_wired", HybridParticipantCapabilityBoundary.CapabilityMaturity.FULLY_WIRED.wireValue)
    }

    @Test
    fun `CONTRACT_FIRST wireValue is contract_first`() {
        assertEquals("contract_first", HybridParticipantCapabilityBoundary.CapabilityMaturity.CONTRACT_FIRST.wireValue)
    }

    // ── HybridParticipantCapabilityBoundary — capability boundary registry ────

    @Test
    fun `HybridCapabilityBoundary ENTRY_COUNT is 6`() {
        assertEquals(6, HybridParticipantCapabilityBoundary.ENTRY_COUNT)
    }

    @Test
    fun `all six HybridCapability values have exactly one entry`() {
        HybridParticipantCapabilityBoundary.HybridCapability.entries.forEach { cap ->
            val count = HybridParticipantCapabilityBoundary.entries.count { it.capability == cap }
            assertEquals("Capability $cap should have exactly one boundary entry", 1, count)
        }
    }

    @Test
    fun `boundaryFor returns non-null for every HybridCapability`() {
        HybridParticipantCapabilityBoundary.HybridCapability.entries.forEach { cap ->
            assertNotNull(HybridParticipantCapabilityBoundary.boundaryFor(cap))
        }
    }

    // ── HybridParticipantCapabilityBoundary — FULLY_WIRED capabilities ────────

    @Test
    fun `STAGED_MESH_EXECUTION is FULLY_WIRED`() {
        assertTrue(HybridParticipantCapabilityBoundary.isFullyWired(HybridParticipantCapabilityBoundary.HybridCapability.STAGED_MESH_EXECUTION))
        assertFalse(HybridParticipantCapabilityBoundary.isContractFirst(HybridParticipantCapabilityBoundary.HybridCapability.STAGED_MESH_EXECUTION))
    }

    @Test
    fun `BARRIER_PARTICIPATION is FULLY_WIRED`() {
        assertTrue(HybridParticipantCapabilityBoundary.isFullyWired(HybridParticipantCapabilityBoundary.HybridCapability.BARRIER_PARTICIPATION))
        assertFalse(HybridParticipantCapabilityBoundary.isContractFirst(HybridParticipantCapabilityBoundary.HybridCapability.BARRIER_PARTICIPATION))
    }

    @Test
    fun `FORMATION_REBALANCE is FULLY_WIRED`() {
        assertTrue(HybridParticipantCapabilityBoundary.isFullyWired(HybridParticipantCapabilityBoundary.HybridCapability.FORMATION_REBALANCE))
        assertFalse(HybridParticipantCapabilityBoundary.isContractFirst(HybridParticipantCapabilityBoundary.HybridCapability.FORMATION_REBALANCE))
    }

    @Test
    fun `fullyWiredCapabilities contains exactly STAGED_MESH_EXECUTION BARRIER_PARTICIPATION FORMATION_REBALANCE`() {
        val fullyWired = HybridParticipantCapabilityBoundary.fullyWiredCapabilities.toSet()
        assertEquals(3, fullyWired.size)
        assertTrue(fullyWired.contains(HybridParticipantCapabilityBoundary.HybridCapability.STAGED_MESH_EXECUTION))
        assertTrue(fullyWired.contains(HybridParticipantCapabilityBoundary.HybridCapability.BARRIER_PARTICIPATION))
        assertTrue(fullyWired.contains(HybridParticipantCapabilityBoundary.HybridCapability.FORMATION_REBALANCE))
    }

    // ── HybridParticipantCapabilityBoundary — CONTRACT_FIRST capabilities ─────

    @Test
    fun `HYBRID_EXECUTE is CONTRACT_FIRST`() {
        assertTrue(HybridParticipantCapabilityBoundary.isContractFirst(HybridParticipantCapabilityBoundary.HybridCapability.HYBRID_EXECUTE))
        assertFalse(HybridParticipantCapabilityBoundary.isFullyWired(HybridParticipantCapabilityBoundary.HybridCapability.HYBRID_EXECUTE))
    }

    @Test
    fun `RAG_QUERY is CONTRACT_FIRST`() {
        assertTrue(HybridParticipantCapabilityBoundary.isContractFirst(HybridParticipantCapabilityBoundary.HybridCapability.RAG_QUERY))
        assertFalse(HybridParticipantCapabilityBoundary.isFullyWired(HybridParticipantCapabilityBoundary.HybridCapability.RAG_QUERY))
    }

    @Test
    fun `CODE_EXECUTE is CONTRACT_FIRST`() {
        assertTrue(HybridParticipantCapabilityBoundary.isContractFirst(HybridParticipantCapabilityBoundary.HybridCapability.CODE_EXECUTE))
        assertFalse(HybridParticipantCapabilityBoundary.isFullyWired(HybridParticipantCapabilityBoundary.HybridCapability.CODE_EXECUTE))
    }

    @Test
    fun `contractFirstCapabilities contains exactly HYBRID_EXECUTE RAG_QUERY CODE_EXECUTE`() {
        val contractFirst = HybridParticipantCapabilityBoundary.contractFirstCapabilities.toSet()
        assertEquals(3, contractFirst.size)
        assertTrue(contractFirst.contains(HybridParticipantCapabilityBoundary.HybridCapability.HYBRID_EXECUTE))
        assertTrue(contractFirst.contains(HybridParticipantCapabilityBoundary.HybridCapability.RAG_QUERY))
        assertTrue(contractFirst.contains(HybridParticipantCapabilityBoundary.HybridCapability.CODE_EXECUTE))
    }

    // ── HybridParticipantCapabilityBoundary — no-silent-degrade rule ──────────

    @Test
    fun `all CONTRACT_FIRST capabilities have non-blank responseContract referencing RESULT_CAPABILITY_MATURITY_TAG`() {
        HybridParticipantCapabilityBoundary.contractFirstCapabilities.forEach { cap ->
            val entry = HybridParticipantCapabilityBoundary.boundaryFor(cap)
            assertTrue(
                "Capability $cap responseContract must reference RESULT_CAPABILITY_MATURITY_TAG",
                entry.responseContract.contains(HybridParticipantCapabilityBoundary.RESULT_CAPABILITY_MATURITY_TAG)
            )
        }
    }

    @Test
    fun `all CONTRACT_FIRST capabilities have non-blank responseContract referencing RESULT_MATURITY_CONTRACT_FIRST`() {
        HybridParticipantCapabilityBoundary.contractFirstCapabilities.forEach { cap ->
            val entry = HybridParticipantCapabilityBoundary.boundaryFor(cap)
            assertTrue(
                "Capability $cap responseContract must reference RESULT_MATURITY_CONTRACT_FIRST",
                entry.responseContract.contains(HybridParticipantCapabilityBoundary.RESULT_MATURITY_CONTRACT_FIRST)
            )
        }
    }

    @Test
    fun `all CONTRACT_FIRST capabilities have non-blank rationale`() {
        HybridParticipantCapabilityBoundary.contractFirstCapabilities.forEach { cap ->
            val entry = HybridParticipantCapabilityBoundary.boundaryFor(cap)
            assertTrue("Capability $cap rationale must be non-blank", entry.rationale.isNotBlank())
        }
    }

    // ── HybridParticipantCapabilityBoundary — wire-tag constants ─────────────

    @Test
    fun `RESULT_CAPABILITY_MATURITY_TAG is capability_maturity`() {
        assertEquals("capability_maturity", HybridParticipantCapabilityBoundary.RESULT_CAPABILITY_MATURITY_TAG)
    }

    @Test
    fun `RESULT_MATURITY_CONTRACT_FIRST is contract_first`() {
        assertEquals("contract_first", HybridParticipantCapabilityBoundary.RESULT_MATURITY_CONTRACT_FIRST)
    }

    @Test
    fun `RESULT_MATURITY_FULLY_WIRED is fully_wired`() {
        assertEquals("fully_wired", HybridParticipantCapabilityBoundary.RESULT_MATURITY_FULLY_WIRED)
    }

    @Test
    fun `REASON_HYBRID_EXECUTOR_NOT_IMPLEMENTED is hybrid_executor_not_implemented`() {
        assertEquals("hybrid_executor_not_implemented", HybridParticipantCapabilityBoundary.REASON_HYBRID_EXECUTOR_NOT_IMPLEMENTED)
    }

    @Test
    fun `REASON_RAG_PIPELINE_NOT_IMPLEMENTED is rag_pipeline_not_implemented`() {
        assertEquals("rag_pipeline_not_implemented", HybridParticipantCapabilityBoundary.REASON_RAG_PIPELINE_NOT_IMPLEMENTED)
    }

    @Test
    fun `REASON_SANDBOX_NOT_IMPLEMENTED is sandbox_not_implemented`() {
        assertEquals("sandbox_not_implemented", HybridParticipantCapabilityBoundary.REASON_SANDBOX_NOT_IMPLEMENTED)
    }

    @Test
    fun `RESULT_MATURITY_CONTRACT_FIRST is distinct from RESULT_MATURITY_FULLY_WIRED`() {
        assertFalse(
            HybridParticipantCapabilityBoundary.RESULT_MATURITY_CONTRACT_FIRST ==
                HybridParticipantCapabilityBoundary.RESULT_MATURITY_FULLY_WIRED
        )
    }

    @Test
    fun `RESULT_MATURITY_CONTRACT_FIRST matches CapabilityMaturity CONTRACT_FIRST wireValue`() {
        assertEquals(
            HybridParticipantCapabilityBoundary.CapabilityMaturity.CONTRACT_FIRST.wireValue,
            HybridParticipantCapabilityBoundary.RESULT_MATURITY_CONTRACT_FIRST
        )
    }

    // ── ParticipantRecoveryReadinessSnapshot — DurabilityTier enum ───────────

    // ── ParticipantRecoveryReadinessSnapshot — field registry ─────────────────

    // ── ParticipantRecoveryReadinessSnapshot — cross_device_enabled_flag ─────

    // ── ParticipantRecoveryReadinessSnapshot — durable_session_id ────────────

    // ── ParticipantRecoveryReadinessSnapshot — active_task_state ─────────────

    // ── ParticipantRecoveryReadinessSnapshot — global_session_assignment ──────

    // ── ParticipantRecoveryReadinessSnapshot — query helpers ──────────────────

    // ── ParticipantRecoveryReadinessSnapshot — wire-key constants ────────────

    // ── StabilizationBaseline — PR-53 entries ─────────────────────────────────

    @Test
    fun `INTRODUCED_PR constant on HybridParticipantCapabilityBoundary is 53`() {
        assertEquals(53, HybridParticipantCapabilityBoundary.INTRODUCED_PR)
    }

}
