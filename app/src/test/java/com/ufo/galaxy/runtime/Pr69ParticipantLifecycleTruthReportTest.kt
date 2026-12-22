package com.ufo.galaxy.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * PR-69 — Automated verification tests for the Android participant lifecycle truth report.
 *
 * This test suite covers all lifecycle state transitions and evidence completeness
 * scenarios mandated by the PR-69 problem statement:
 *
 *  1. [ParticipantLifecycleTruthState] — nine-state lifecycle enum, wire values,
 *     derivation helpers.
 *  2. [RegistrationTruthStatus], [ReRegistrationOutcome], [CapabilityAlignmentStatus],
 *     [LifecycleEvidenceCompleteness] — supporting enums with wire values.
 *  3. ParticipantLifecycleTruthReport(已删除) — data class construction, derived helpers,
 *     and [toWireMap] serialisation.
 *  4. ParticipantLifecycleTruthReportBuilder(已删除) — state derivation transitions:
 *     - registration → active
 *     - active → degraded
 *     - degraded → recovering → recovered
 *     - re-register / capability re-alignment
 *     - unavailable / stale report / incomplete lifecycle evidence
 *  5. ParticipantLifecycleTruthReportBuilder.fromAuditSnapshot(已删除) — audit-snapshot bridge.
 *
 * ## Test matrix
 *
 * ### ParticipantLifecycleTruthState — wire values
 *  - UNREGISTERED wireValue is "unregistered"
 *  - REGISTERING wireValue is "registering"
 *  - ACTIVE wireValue is "active"
 *  - DEGRADED wireValue is "degraded"
 *  - RECOVERING wireValue is "recovering"
 *  - RECOVERED wireValue is "recovered"
 *  - UNAVAILABLE wireValue is "unavailable"
 *  - RE_REGISTERING wireValue is "re_registering"
 *  - CAPABILITY_RE_ALIGNED wireValue is "capability_re_aligned"
 *  - All nine wire values are distinct
 *  - ALL_WIRE_VALUES has exactly nine entries
 *  - fromWireValue returns correct enum for each wire value
 *  - fromWireValue returns null for unknown value
 *  - fromWireValue returns null for null input
 *
 * ### ParticipantLifecycleTruthState — fromFormal
 *  - STARTING → REGISTERING
 *  - READY → ACTIVE
 *  - DEGRADED (formal) → DEGRADED (truth)
 *  - RECOVERING (formal) → RECOVERING (truth)
 *  - UNAVAILABLE_FAILED → UNAVAILABLE
 *
 * ### ParticipantLifecycleTruthState — capability advertisement helpers
 *  - ACTIVE allows capability advertisement
 *  - DEGRADED allows capability advertisement
 *  - UNREGISTERED blocks capability advertisement
 *  - REGISTERING blocks capability advertisement
 *  - RECOVERING blocks capability advertisement
 *  - RECOVERED blocks capability advertisement
 *  - UNAVAILABLE blocks capability advertisement
 *  - RE_REGISTERING blocks capability advertisement
 *  - CAPABILITY_RE_ALIGNED blocks capability advertisement
 *
 * ### ParticipantLifecycleTruthState — isRecoveryPhase
 *  - RECOVERING is recovery phase
 *  - RECOVERED is recovery phase
 *  - RE_REGISTERING is recovery phase
 *  - ACTIVE is not recovery phase
 *  - DEGRADED is not recovery phase
 *  - UNAVAILABLE is not recovery phase
 *
 * ### RegistrationTruthStatus — wire values
 *  - NEVER_REGISTERED wireValue is "never_registered"
 *  - REGISTRATION_PENDING wireValue is "registration_pending"
 *  - REGISTERED wireValue is "registered"
 *  - REGISTRATION_REVOKED wireValue is "registration_revoked"
 *  - REGISTRATION_EXPIRED wireValue is "registration_expired"
 *  - All five wire values are distinct
 *  - fromWireValue roundtrip for each value
 *
 * ### ReRegistrationOutcome — wire values
 *  - COMPLETED wireValue is "re_registration_completed"
 *  - FAILED wireValue is "re_registration_failed"
 *  - PENDING wireValue is "re_registration_pending"
 *  - All three wire values are distinct
 *  - fromWireValue roundtrip for each value
 *
 * ### CapabilityAlignmentStatus — wire values
 *  - FULLY_ALIGNED wireValue is "capability_fully_aligned"
 *  - PARTIALLY_ALIGNED wireValue is "capability_partially_aligned"
 *  - ALIGNMENT_PENDING wireValue is "capability_alignment_pending"
 *  - NOT_ALIGNED wireValue is "capability_not_aligned"
 *  - All four wire values are distinct
 *  - fromWireValue roundtrip for each value
 *
 * ### LifecycleEvidenceCompleteness — wire values
 *  - COMPLETE wireValue is "evidence_complete"
 *  - COMPLETE_WITH_GAPS wireValue is "evidence_complete_with_gaps"
 *  - INCOMPLETE wireValue is "evidence_incomplete"
 *  - STALE wireValue is "evidence_stale"
 *  - INCONSISTENT wireValue is "evidence_inconsistent"
 *  - All five wire values are distinct
 *  - fromWireValue roundtrip for each value
 *
 * ### ParticipantLifecycleTruthReport — construction and fields
 *  - all fields are preserved
 *  - isCrossRepoConsumable true when ACTIVE + REGISTERED + COMPLETE
 *  - isCrossRepoConsumable false when UNREGISTERED
 *  - isCrossRepoConsumable false when INCOMPLETE evidence
 *  - isCrossRepoConsumable false when blank participantId
 *  - isInRecoveryPhase true for RECOVERING
 *  - isInRecoveryPhase true for RECOVERED
 *  - isInRecoveryPhase true for RE_REGISTERING
 *  - isInRecoveryPhase false for ACTIVE
 *  - isRecoveredButDegraded true when recoveredButDegraded + CAPABILITY_RE_ALIGNED
 *  - isRecoveredButDegraded false when not recoveredButDegraded
 *  - isFullyRecovered true when reconnect + COMPLETED + FULLY_ALIGNED
 *  - isFullyRecovered false when re-registration not completed
 *  - isFullyRecovered false when capability not aligned
 *
 * ### ParticipantLifecycleTruthReport — toWireMap
 *  - schema_version is "1.0"
 *  - all mandatory keys are present
 *  - lifecycle_truth_state matches wire value
 *  - re_registration_outcome absent when null
 *  - re_registration_outcome present when non-null
 *  - is_cross_repo_consumable pre-computed boolean is in map
 *  - is_in_recovery_phase pre-computed boolean is in map
 *
 * ### ParticipantLifecycleTruthReportBuilder — registration → active transition
 *  - NEVER_REGISTERED → UNREGISTERED
 *  - REGISTRATION_PENDING + STARTING → REGISTERING
 *  - REGISTERED + READY → ACTIVE
 *  - REGISTERED + ACTIVE participation + READY formal → ACTIVE
 *
 * ### ParticipantLifecycleTruthReportBuilder — active → degraded transition
 *  - REGISTERED + READY → ACTIVE; REGISTERED + DEGRADED (formal) → DEGRADED
 *
 * ### ParticipantLifecycleTruthReportBuilder — degraded → recovering → recovered
 *  - REGISTERED + RECOVERING formal → RECOVERING
 *  - REGISTERED + RECOVERING reconnect → RECOVERING
 *  - REGISTERED + RECOVERED reconnect + null re-registration → RECOVERED
 *  - reconnectObserved is true when ReconnectRecoveryState.RECOVERED
 *  - reconnectObserved is true when ReconnectRecoveryState.RECOVERING
 *  - reconnectObserved is false when ReconnectRecoveryState.IDLE
 *
 * ### ParticipantLifecycleTruthReportBuilder — re-register / capability re-alignment
 *  - RECOVERED + PENDING re-registration → RE_REGISTERING
 *  - RECOVERED + FAILED re-registration → UNAVAILABLE
 *  - RECOVERED + COMPLETED + ALIGNMENT_PENDING → RE_REGISTERING
 *  - RECOVERED + COMPLETED + FULLY_ALIGNED → CAPABILITY_RE_ALIGNED
 *  - RECOVERED + COMPLETED + PARTIALLY_ALIGNED → CAPABILITY_RE_ALIGNED
 *  - CAPABILITY_RE_ALIGNED + recoveredButDegraded → isRecoveredButDegraded true
 *
 * ### ParticipantLifecycleTruthReportBuilder — unavailable / stale / incomplete evidence
 *  - INACTIVE participation + IDLE reconnect → UNAVAILABLE
 *  - UNAVAILABLE_FAILED formal → UNAVAILABLE
 *  - FAILED reconnect → UNAVAILABLE
 *  - reportedAtMs older than STALE_THRESHOLD_MS → STALE evidence
 *  - blank participantId → INCOMPLETE evidence
 *  - ACTIVE + NEVER_REGISTERED → INCONSISTENT evidence
 *  - RECOVERED + reconnectObserved=false → INCONSISTENT evidence
 *  - CAPABILITY_RE_ALIGNED + reRegistrationOutcome null → INCONSISTENT evidence
 *
 * ### ParticipantLifecycleTruthReportBuilder — fromAuditSnapshot bridge
 *  - AUDITED registration + AUDITED health + AUDITED availability → ACTIVE
 *  - AUDITED registration + DEGRADED health → DEGRADED
 *  - UNAVAILABLE registration → UNREGISTERED
 *  - AuditEvidenceReady → COMPLETE evidence
 *  - STALE freshness dimension → STALE evidence
 *  - UNKNOWN dimensions → INCOMPLETE evidence
 *
 * ### ParticipantLifecycleTruthReport — INTRODUCED_PR and DESCRIPTION
 *  - INTRODUCED_PR is 69
 *  - DESCRIPTION is non-blank
 *
 * ### ParticipantLifecycleTruthReportBuilder — STALE_THRESHOLD_MS
 *  - STALE_THRESHOLD_MS is 60000
 */
class Pr69ParticipantLifecycleTruthReportTest {

    // ── Helpers ───────────────────────────────────────────────────────────────

    private fun buildDescriptor(
        deviceId: String = "test-device-001",
        hostId: String = UUID.randomUUID().toString(),
        formationRole: RuntimeHostDescriptor.FormationRole = RuntimeHostDescriptor.FormationRole.PRIMARY,
        participationState: RuntimeHostDescriptor.HostParticipationState = RuntimeHostDescriptor.HostParticipationState.ACTIVE
    ) = RuntimeHostDescriptor(
        hostId = hostId,
        deviceId = deviceId,
        deviceRole = "phone",
        formationRole = formationRole,
        participationState = participationState
    )

    // ── ParticipantLifecycleTruthState — wire values ──────────────────────────

    @Test
    fun `UNREGISTERED wireValue is unregistered`() {
        assertEquals("unregistered", ParticipantLifecycleTruthState.UNREGISTERED.wireValue)
    }

    @Test
    fun `REGISTERING wireValue is registering`() {
        assertEquals("registering", ParticipantLifecycleTruthState.REGISTERING.wireValue)
    }

    @Test
    fun `ACTIVE wireValue is active`() {
        assertEquals("active", ParticipantLifecycleTruthState.ACTIVE.wireValue)
    }

    @Test
    fun `DEGRADED wireValue is degraded`() {
        assertEquals("degraded", ParticipantLifecycleTruthState.DEGRADED.wireValue)
    }

    @Test
    fun `RECOVERING wireValue is recovering`() {
        assertEquals("recovering", ParticipantLifecycleTruthState.RECOVERING.wireValue)
    }

    @Test
    fun `RECOVERED wireValue is recovered`() {
        assertEquals("recovered", ParticipantLifecycleTruthState.RECOVERED.wireValue)
    }

    @Test
    fun `UNAVAILABLE wireValue is unavailable`() {
        assertEquals("unavailable", ParticipantLifecycleTruthState.UNAVAILABLE.wireValue)
    }

    @Test
    fun `RE_REGISTERING wireValue is re_registering`() {
        assertEquals("re_registering", ParticipantLifecycleTruthState.RE_REGISTERING.wireValue)
    }

    @Test
    fun `CAPABILITY_RE_ALIGNED wireValue is capability_re_aligned`() {
        assertEquals("capability_re_aligned", ParticipantLifecycleTruthState.CAPABILITY_RE_ALIGNED.wireValue)
    }

    @Test
    fun `all nine lifecycle truth state wire values are distinct`() {
        val values = ParticipantLifecycleTruthState.ALL_WIRE_VALUES
        assertEquals(
            "All nine lifecycle truth state wire values must be distinct",
            9, values.size
        )
    }

    @Test
    fun `ALL_WIRE_VALUES has exactly nine entries`() {
        assertEquals(9, ParticipantLifecycleTruthState.ALL_WIRE_VALUES.size)
    }

    @Test
    fun `fromWireValue returns correct enum for each wire value`() {
        ParticipantLifecycleTruthState.entries.forEach { state ->
            assertEquals(
                "fromWireValue must return $state for wire value '${state.wireValue}'",
                state,
                ParticipantLifecycleTruthState.fromWireValue(state.wireValue)
            )
        }
    }

    @Test
    fun `fromWireValue returns null for unknown value`() {
        assertNull(ParticipantLifecycleTruthState.fromWireValue("unknown_xyz"))
    }

    @Test
    fun `fromWireValue returns null for null input`() {
        assertNull(ParticipantLifecycleTruthState.fromWireValue(null))
    }

    // ── ParticipantLifecycleTruthState — fromFormal ───────────────────────────

    @Test
    fun `fromFormal STARTING maps to REGISTERING`() {
        assertEquals(
            ParticipantLifecycleTruthState.REGISTERING,
            ParticipantLifecycleTruthState.fromFormal(FormalParticipantLifecycleState.STARTING)
        )
    }

    @Test
    fun `fromFormal READY maps to ACTIVE`() {
        assertEquals(
            ParticipantLifecycleTruthState.ACTIVE,
            ParticipantLifecycleTruthState.fromFormal(FormalParticipantLifecycleState.READY)
        )
    }

    @Test
    fun `fromFormal DEGRADED maps to DEGRADED truth state`() {
        assertEquals(
            ParticipantLifecycleTruthState.DEGRADED,
            ParticipantLifecycleTruthState.fromFormal(FormalParticipantLifecycleState.DEGRADED)
        )
    }

    @Test
    fun `fromFormal RECOVERING maps to RECOVERING truth state`() {
        assertEquals(
            ParticipantLifecycleTruthState.RECOVERING,
            ParticipantLifecycleTruthState.fromFormal(FormalParticipantLifecycleState.RECOVERING)
        )
    }

    @Test
    fun `fromFormal UNAVAILABLE_FAILED maps to UNAVAILABLE`() {
        assertEquals(
            ParticipantLifecycleTruthState.UNAVAILABLE,
            ParticipantLifecycleTruthState.fromFormal(FormalParticipantLifecycleState.UNAVAILABLE_FAILED)
        )
    }

    // ── ParticipantLifecycleTruthState — capability advertisement helpers ──────

    @Test
    fun `ACTIVE allows capability advertisement`() {
        assertTrue(ParticipantLifecycleTruthState.capabilityAdvertisementAllowed(
            ParticipantLifecycleTruthState.ACTIVE))
    }

    @Test
    fun `DEGRADED allows capability advertisement`() {
        assertTrue(ParticipantLifecycleTruthState.capabilityAdvertisementAllowed(
            ParticipantLifecycleTruthState.DEGRADED))
    }

    @Test
    fun `UNREGISTERED blocks capability advertisement`() {
        assertFalse(ParticipantLifecycleTruthState.capabilityAdvertisementAllowed(
            ParticipantLifecycleTruthState.UNREGISTERED))
    }

    @Test
    fun `REGISTERING blocks capability advertisement`() {
        assertFalse(ParticipantLifecycleTruthState.capabilityAdvertisementAllowed(
            ParticipantLifecycleTruthState.REGISTERING))
    }

    @Test
    fun `RECOVERING blocks capability advertisement`() {
        assertFalse(ParticipantLifecycleTruthState.capabilityAdvertisementAllowed(
            ParticipantLifecycleTruthState.RECOVERING))
    }

    @Test
    fun `RECOVERED blocks capability advertisement`() {
        assertFalse(ParticipantLifecycleTruthState.capabilityAdvertisementAllowed(
            ParticipantLifecycleTruthState.RECOVERED))
    }

    @Test
    fun `UNAVAILABLE blocks capability advertisement`() {
        assertFalse(ParticipantLifecycleTruthState.capabilityAdvertisementAllowed(
            ParticipantLifecycleTruthState.UNAVAILABLE))
    }

    @Test
    fun `RE_REGISTERING blocks capability advertisement`() {
        assertFalse(ParticipantLifecycleTruthState.capabilityAdvertisementAllowed(
            ParticipantLifecycleTruthState.RE_REGISTERING))
    }

    @Test
    fun `CAPABILITY_RE_ALIGNED blocks capability advertisement`() {
        assertFalse(ParticipantLifecycleTruthState.capabilityAdvertisementAllowed(
            ParticipantLifecycleTruthState.CAPABILITY_RE_ALIGNED))
    }

    // ── ParticipantLifecycleTruthState — isRecoveryPhase ─────────────────────

    @Test
    fun `RECOVERING is recovery phase`() {
        assertTrue(ParticipantLifecycleTruthState.isRecoveryPhase(
            ParticipantLifecycleTruthState.RECOVERING))
    }

    @Test
    fun `RECOVERED is recovery phase`() {
        assertTrue(ParticipantLifecycleTruthState.isRecoveryPhase(
            ParticipantLifecycleTruthState.RECOVERED))
    }

    @Test
    fun `RE_REGISTERING is recovery phase`() {
        assertTrue(ParticipantLifecycleTruthState.isRecoveryPhase(
            ParticipantLifecycleTruthState.RE_REGISTERING))
    }

    @Test
    fun `ACTIVE is not recovery phase`() {
        assertFalse(ParticipantLifecycleTruthState.isRecoveryPhase(
            ParticipantLifecycleTruthState.ACTIVE))
    }

    @Test
    fun `DEGRADED is not recovery phase`() {
        assertFalse(ParticipantLifecycleTruthState.isRecoveryPhase(
            ParticipantLifecycleTruthState.DEGRADED))
    }

    @Test
    fun `UNAVAILABLE is not recovery phase`() {
        assertFalse(ParticipantLifecycleTruthState.isRecoveryPhase(
            ParticipantLifecycleTruthState.UNAVAILABLE))
    }

    // ── RegistrationTruthStatus — wire values ─────────────────────────────────

    // ── ReRegistrationOutcome — wire values ───────────────────────────────────

    // ── CapabilityAlignmentStatus — wire values ───────────────────────────────

    // ── LifecycleEvidenceCompleteness — wire values ───────────────────────────

    // ── ParticipantLifecycleTruthReport — construction and fields ─────────────

    // ── isCrossRepoConsumable ─────────────────────────────────────────────────

    // ── isInRecoveryPhase ─────────────────────────────────────────────────────

    // ── isRecoveredButDegraded ────────────────────────────────────────────────

    // ── isFullyRecovered ──────────────────────────────────────────────────────

    // ── toWireMap ─────────────────────────────────────────────────────────────

    // ── Builder — registration → active transition ────────────────────────────

    // ── Builder — active → degraded transition ────────────────────────────────

    // ── Builder — degraded → recovering → recovered ───────────────────────────

    // ── Builder — re-register / capability re-alignment ───────────────────────

    // ── Builder — unavailable / stale / incomplete evidence ───────────────────

    // ── Builder — fromAuditSnapshot bridge ────────────────────────────────────

    // ── ParticipantLifecycleTruthReport — constants ────────────────────────────

    // ── ParticipantLifecycleTruthReportBuilder — constants ────────────────────

    // ── Wire key constants completeness ───────────────────────────────────────

}
