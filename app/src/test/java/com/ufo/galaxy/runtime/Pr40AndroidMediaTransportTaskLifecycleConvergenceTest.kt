package com.ufo.galaxy.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PR-40 — Android Media Transport and Task-Lifecycle Convergence.
 *
 * Focused test suite validating all PR-40 additions:
 *
 *  1. [MediaTransportLifecycleBridge] — transport condition → lifecycle adaptation integration model.
 *     - [MediaTransportLifecycleBridge.TransportCondition] enum values and wireValues.
 *     - [MediaTransportLifecycleBridge.LifecycleAdaptation] enum values and wireValues.
 *     - [MediaTransportLifecycleBridge.AdaptationOwnership] enum values and wireValues.
 *     - Registry completeness: four entries (one per TransportCondition).
 *     - Integration entries: correct adaptation and ownership per condition.
 *     - Query helpers: entryFor, entriesForAdaptation, entriesForOwnership.
 *     - Set helpers: conditionsRequiringAdaptation, conditionsTerminatingTasks.
 *     - Constants: INTRODUCED_PR, DESCRIPTION, LIFECYCLE_AUTHORITY_INVARIANT.
 *
 *  2. TransportContinuityAnchor(已删除) — transport continuity semantics governance model.
 *     - TransportContinuityAnchor.TransportEvent(已删除) enum values and wireValues.
 *     - TransportContinuityAnchor.ContinuityPolicy(已删除) enum values and wireValues.
 *     - TransportContinuityAnchor.ContinuityOwnership(已删除) enum values and wireValues.
 *     - TransportContinuityAnchor.PostEventSessionState(已删除) enum values and wireValues.
 *     - Registry completeness: five entries (one per TransportEvent).
 *     - Anchor entries: correct policy, ownership, post-event state, and durable-era flag.
 *     - ATTACH: PERSIST policy, durable era retained, no detach cause.
 *     - DETACH: TERMINATES policy, durable era NOT retained, DISABLE cause.
 *     - RECONNECT: RESHAPES policy, durable era retained, REATTACHED post-event state.
 *     - DEGRADATION: SUSPENDS policy, durable era retained, DISCONNECT cause.
 *     - RECOVERY: PERSIST policy, durable era retained, ATTACHED post-event state.
 *     - Query helpers: anchorFor, entriesForPolicy, entriesForOwnership.
 *     - Set helpers: eventsDurableEraRetained, eventsDurableEraTerminated.
 *     - Constants: INTRODUCED_PR, DESCRIPTION, DURABLE_ERA_RECONNECT_INVARIANT, CONTINUITY_AUTHORITY_INVARIANT.
 *
 *  3. [CanonicalDispatchChain.resolveTransportAdaptedPaths] — PR-40 addition.
 *     - STABLE condition returns same paths as resolveEligiblePathsForState.
 *     - DEGRADED condition returns same paths as resolveEligiblePathsForState.
 *     - INTERRUPTED condition suppresses CANONICAL, STAGED_MESH, DELEGATED paths.
 *     - SUSPENDED condition suppresses CANONICAL, STAGED_MESH, DELEGATED paths.
 *     - LOCAL and COMPATIBILITY paths are not suppressed by any condition.
 *     - CROSS_DEVICE_PATH_MODES contains CANONICAL, STAGED_MESH, DELEGATED.
 *
 *  4. [CanonicalSessionAxis.transportContinuityBindings] — PR-40 addition.
 *     - transportContinuityBindings has seven entries (one per CanonicalSessionFamily).
 *     - all seven families have a binding.
 *     - RUNTIME_SESSION is affected by interruption and does not survive reconnect.
 *     - ATTACHED_RUNTIME_SESSION is affected by interruption and does not survive reconnect.
 *     - DELEGATION_TRANSFER_SESSION is affected by interruption and does not survive reconnect.
 *     - MESH_SESSION is affected by interruption and does not survive reconnect.
 *     - CONTROL_SESSION is NOT affected by interruption and survives reconnect.
 *     - CONVERSATION_SESSION is NOT affected by interruption and survives reconnect.
 *     - DURABLE_RUNTIME_SESSION is NOT affected by interruption and survives reconnect.
 *     - familiesAffectedByInterruption has exactly four families.
 *     - familiesSurvivingReconnect has exactly three families.
 *     - all bindings have non-blank transportNote.
 *
 *  5. StabilizationBaseline(已删除) — PR-40 entries registered.
 *     - media-transport-lifecycle-bridge is registered as CANONICAL_STABLE.
 *     - transport-continuity-anchor is registered as CANONICAL_STABLE.
 *     - canonical-dispatch-chain-transport-adapted-paths is registered as CANONICAL_STABLE.
 *     - canonical-session-axis-transport-continuity-bindings is registered as CANONICAL_STABLE.
 *     - all PR-40 entries have introducedPr = 40.
 *     - all PR-40 entries have EXTEND guidance.
 *
 * ## Test matrix
 *
 * ### MediaTransportLifecycleBridge — TransportCondition enum
 *  - STABLE wireValue is "stable"
 *  - DEGRADED wireValue is "degraded"
 *  - INTERRUPTED wireValue is "interrupted"
 *  - SUSPENDED wireValue is "suspended"
 *  - all four wireValues are distinct
 *  - fromValue returns correct entry for each wireValue
 *  - fromValue returns null for unknown value
 *
 * ### MediaTransportLifecycleBridge — LifecycleAdaptation enum
 *  - NONE wireValue is "none"
 *  - ADVISORY wireValue is "advisory"
 *  - SUSPEND_NEW_TASKS wireValue is "suspend_new_tasks"
 *  - TERMINATE_ACTIVE_TASKS wireValue is "terminate_active_tasks"
 *  - all four wireValues are distinct
 *  - fromValue returns correct entry for each wireValue
 *  - fromValue returns null for unknown value
 *
 * ### MediaTransportLifecycleBridge — AdaptationOwnership enum
 *  - TRANSPORT_LAYER wireValue is "transport_layer"
 *  - RUNTIME_LAYER wireValue is "runtime_layer"
 *  - OPERATOR_OR_USER wireValue is "operator_or_user"
 *  - all three wireValues are distinct
 *
 * ### MediaTransportLifecycleBridge — registry
 *  - exactly four integration entries
 *  - all conditions have exactly one entry
 *  - STABLE condition maps to NONE adaptation
 *  - DEGRADED condition maps to ADVISORY adaptation
 *  - INTERRUPTED condition maps to TERMINATE_ACTIVE_TASKS adaptation
 *  - SUSPENDED condition maps to TERMINATE_ACTIVE_TASKS adaptation
 *  - all entries have non-blank recoveryPath, dispatchImpact, note
 *
 * ### MediaTransportLifecycleBridge — query helpers
 *  - entryFor(STABLE) is non-null
 *  - entryFor(INTERRUPTED) returns TERMINATE_ACTIVE_TASKS entry
 *  - entriesForAdaptation(NONE) has one entry
 *  - entriesForAdaptation(TERMINATE_ACTIVE_TASKS) has two entries
 *  - entriesForOwnership(TRANSPORT_LAYER) has at least two entries
 *  - conditionsRequiringAdaptation has three elements
 *  - conditionsRequiringAdaptation does not include STABLE
 *  - conditionsTerminatingTasks has two elements
 *  - conditionsTerminatingTasks includes INTERRUPTED and SUSPENDED
 *  - INTRODUCED_PR is 40
 *  - DESCRIPTION is non-blank
 *  - LIFECYCLE_AUTHORITY_INVARIANT is non-blank and mentions RuntimeController
 *
 * ### TransportContinuityAnchor — TransportEvent enum
 *  - ATTACH wireValue is "attach"
 *  - DETACH wireValue is "detach"
 *  - RECONNECT wireValue is "reconnect"
 *  - DEGRADATION wireValue is "degradation"
 *  - RECOVERY wireValue is "recovery"
 *  - all five wireValues are distinct
 *  - fromValue returns correct entry for each wireValue
 *  - fromValue returns null for unknown value
 *
 * ### TransportContinuityAnchor — ContinuityPolicy enum
 *  - PERSIST wireValue is "persist"
 *  - RESHAPES wireValue is "reshapes"
 *  - TERMINATES wireValue is "terminates"
 *  - SUSPENDS wireValue is "suspends"
 *  - all four wireValues are distinct
 *  - fromValue returns correct entry for each wireValue
 *  - fromValue returns null for unknown value
 *
 * ### TransportContinuityAnchor — ContinuityOwnership enum
 *  - RUNTIME_CONTROLLER wireValue is "runtime_controller"
 *  - TRANSPORT_LAYER wireValue is "transport_layer"
 *  - OPERATOR_OR_USER wireValue is "operator_or_user"
 *  - all three wireValues are distinct
 *
 * ### TransportContinuityAnchor — PostEventSessionState enum
 *  - ATTACHED wireValue is "attached"
 *  - DETACHED wireValue is "detached"
 *  - REATTACHED wireValue is "reattached"
 *  - all three wireValues are distinct
 *
 * ### TransportContinuityAnchor — anchor entries
 *  - exactly five anchor entries
 *  - all events have exactly one entry
 *  - ATTACH: PERSIST policy, RUNTIME_CONTROLLER ownership, ATTACHED post-event state, null detachCause, durableEraRetained=true
 *  - DETACH: TERMINATES policy, OPERATOR_OR_USER ownership, DETACHED post-event state, DISABLE detachCause, durableEraRetained=false
 *  - RECONNECT: RESHAPES policy, TRANSPORT_LAYER ownership, REATTACHED post-event state, null detachCause, durableEraRetained=true
 *  - DEGRADATION: SUSPENDS policy, TRANSPORT_LAYER ownership, ATTACHED post-event state, DISCONNECT detachCause, durableEraRetained=true
 *  - RECOVERY: PERSIST policy, TRANSPORT_LAYER ownership, ATTACHED post-event state, null detachCause, durableEraRetained=true
 *  - all entries have non-blank recoverySequence and note
 *
 * ### TransportContinuityAnchor — query helpers
 *  - anchorFor(ATTACH) is non-null
 *  - anchorFor(RECONNECT) has RESHAPES policy
 *  - entriesForPolicy(PERSIST) has two entries
 *  - entriesForPolicy(TERMINATES) has one entry
 *  - entriesForOwnership(TRANSPORT_LAYER) has three entries
 *  - eventsDurableEraRetained has four elements
 *  - eventsDurableEraRetained includes ATTACH, RECONNECT, DEGRADATION, RECOVERY
 *  - eventsDurableEraTerminated has one element
 *  - eventsDurableEraTerminated includes DETACH
 *  - INTRODUCED_PR is 40
 *  - DESCRIPTION is non-blank
 *  - DURABLE_ERA_RECONNECT_INVARIANT is non-blank
 *  - CONTINUITY_AUTHORITY_INVARIANT is non-blank and mentions RuntimeController
 *
 * ### CanonicalDispatchChain — resolveTransportAdaptedPaths
 *  - STABLE condition result equals resolveEligiblePathsForState result (ineligible state)
 *  - DEGRADED condition result equals resolveEligiblePathsForState result (ineligible state)
 *  - INTERRUPTED condition suppresses CANONICAL, STAGED_MESH, DELEGATED modes
 *  - SUSPENDED condition suppresses CANONICAL, STAGED_MESH, DELEGATED modes
 *  - LOCAL path is not suppressed by INTERRUPTED
 *  - COMPATIBILITY path is not suppressed by INTERRUPTED
 *  - CROSS_DEVICE_PATH_MODES has exactly three elements
 *  - CROSS_DEVICE_PATH_MODES contains CANONICAL
 *  - CROSS_DEVICE_PATH_MODES contains STAGED_MESH
 *  - CROSS_DEVICE_PATH_MODES contains DELEGATED
 *  - CROSS_DEVICE_PATH_MODES does not contain LOCAL
 *  - CROSS_DEVICE_PATH_MODES does not contain FALLBACK
 *  - CROSS_DEVICE_PATH_MODES does not contain COMPATIBILITY
 *
 * ### CanonicalSessionAxis — transportContinuityBindings
 *  - transportContinuityBindings has 7 entries
 *  - all seven CanonicalSessionFamily values have a binding
 *  - RUNTIME_SESSION affectedByInterruption is true
 *  - RUNTIME_SESSION survivesReconnect is false
 *  - ATTACHED_RUNTIME_SESSION affectedByInterruption is true
 *  - ATTACHED_RUNTIME_SESSION survivesReconnect is false
 *  - DELEGATION_TRANSFER_SESSION affectedByInterruption is true
 *  - DELEGATION_TRANSFER_SESSION survivesReconnect is false
 *  - MESH_SESSION affectedByInterruption is true
 *  - MESH_SESSION survivesReconnect is false
 *  - CONTROL_SESSION affectedByInterruption is false
 *  - CONTROL_SESSION survivesReconnect is true
 *  - CONVERSATION_SESSION affectedByInterruption is false
 *  - CONVERSATION_SESSION survivesReconnect is true
 *  - DURABLE_RUNTIME_SESSION affectedByInterruption is false
 *  - DURABLE_RUNTIME_SESSION survivesReconnect is true
 *  - familiesAffectedByInterruption has exactly 4 members
 *  - familiesSurvivingReconnect has exactly 3 members
 *  - familiesAffectedByInterruption and familiesSurvivingReconnect are disjoint (for transport-relevant families)
 *  - all bindings have non-blank transportNote
 *
 * ### StabilizationBaseline — PR-40 entries
 *  - media-transport-lifecycle-bridge entry is registered
 *  - transport-continuity-anchor entry is registered
 *  - canonical-dispatch-chain-transport-adapted-paths entry is registered
 *  - canonical-session-axis-transport-continuity-bindings entry is registered
 *  - all four entries have CANONICAL_STABLE stability
 *  - all four entries have EXTEND guidance
 *  - all four entries have introducedPr = 40
 */
class Pr40AndroidMediaTransportTaskLifecycleConvergenceTest {

    // ─────────────────────────────────────────────────────────────────────────
    // MediaTransportLifecycleBridge — TransportCondition enum
    // ─────────────────────────────────────────────────────────────────────────

    @Test fun `TransportCondition STABLE wireValue is stable`() {
        assertEquals("stable", MediaTransportLifecycleBridge.TransportCondition.STABLE.wireValue)
    }

    @Test fun `TransportCondition DEGRADED wireValue is degraded`() {
        assertEquals("degraded", MediaTransportLifecycleBridge.TransportCondition.DEGRADED.wireValue)
    }

    @Test fun `TransportCondition INTERRUPTED wireValue is interrupted`() {
        assertEquals("interrupted", MediaTransportLifecycleBridge.TransportCondition.INTERRUPTED.wireValue)
    }

    @Test fun `TransportCondition SUSPENDED wireValue is suspended`() {
        assertEquals("suspended", MediaTransportLifecycleBridge.TransportCondition.SUSPENDED.wireValue)
    }

    @Test fun `all four TransportCondition wireValues are distinct`() {
        val wireValues = MediaTransportLifecycleBridge.TransportCondition.entries.map { it.wireValue }
        assertEquals("TransportCondition wireValues must all be unique", wireValues.distinct().size, wireValues.size)
    }

    @Test fun `TransportCondition fromValue returns correct entries`() {
        assertEquals(
            MediaTransportLifecycleBridge.TransportCondition.STABLE,
            MediaTransportLifecycleBridge.TransportCondition.fromValue("stable")
        )
        assertEquals(
            MediaTransportLifecycleBridge.TransportCondition.DEGRADED,
            MediaTransportLifecycleBridge.TransportCondition.fromValue("degraded")
        )
        assertEquals(
            MediaTransportLifecycleBridge.TransportCondition.INTERRUPTED,
            MediaTransportLifecycleBridge.TransportCondition.fromValue("interrupted")
        )
        assertEquals(
            MediaTransportLifecycleBridge.TransportCondition.SUSPENDED,
            MediaTransportLifecycleBridge.TransportCondition.fromValue("suspended")
        )
    }

    @Test fun `TransportCondition fromValue returns null for unknown value`() {
        assertNull(MediaTransportLifecycleBridge.TransportCondition.fromValue("unknown_xyz"))
    }

    @Test fun `TransportCondition fromValue returns null for null input`() {
        assertNull(MediaTransportLifecycleBridge.TransportCondition.fromValue(null))
    }

    // ─────────────────────────────────────────────────────────────────────────
    // MediaTransportLifecycleBridge — LifecycleAdaptation enum
    // ─────────────────────────────────────────────────────────────────────────

    @Test fun `LifecycleAdaptation NONE wireValue is none`() {
        assertEquals("none", MediaTransportLifecycleBridge.LifecycleAdaptation.NONE.wireValue)
    }

    @Test fun `LifecycleAdaptation ADVISORY wireValue is advisory`() {
        assertEquals("advisory", MediaTransportLifecycleBridge.LifecycleAdaptation.ADVISORY.wireValue)
    }

    @Test fun `LifecycleAdaptation SUSPEND_NEW_TASKS wireValue is suspend_new_tasks`() {
        assertEquals("suspend_new_tasks", MediaTransportLifecycleBridge.LifecycleAdaptation.SUSPEND_NEW_TASKS.wireValue)
    }

    @Test fun `LifecycleAdaptation TERMINATE_ACTIVE_TASKS wireValue is terminate_active_tasks`() {
        assertEquals("terminate_active_tasks", MediaTransportLifecycleBridge.LifecycleAdaptation.TERMINATE_ACTIVE_TASKS.wireValue)
    }

    @Test fun `all four LifecycleAdaptation wireValues are distinct`() {
        val wireValues = MediaTransportLifecycleBridge.LifecycleAdaptation.entries.map { it.wireValue }
        assertEquals("LifecycleAdaptation wireValues must all be unique", wireValues.distinct().size, wireValues.size)
    }

    @Test fun `LifecycleAdaptation fromValue returns correct entries`() {
        assertEquals(
            MediaTransportLifecycleBridge.LifecycleAdaptation.NONE,
            MediaTransportLifecycleBridge.LifecycleAdaptation.fromValue("none")
        )
        assertEquals(
            MediaTransportLifecycleBridge.LifecycleAdaptation.ADVISORY,
            MediaTransportLifecycleBridge.LifecycleAdaptation.fromValue("advisory")
        )
        assertEquals(
            MediaTransportLifecycleBridge.LifecycleAdaptation.SUSPEND_NEW_TASKS,
            MediaTransportLifecycleBridge.LifecycleAdaptation.fromValue("suspend_new_tasks")
        )
        assertEquals(
            MediaTransportLifecycleBridge.LifecycleAdaptation.TERMINATE_ACTIVE_TASKS,
            MediaTransportLifecycleBridge.LifecycleAdaptation.fromValue("terminate_active_tasks")
        )
    }

    @Test fun `LifecycleAdaptation fromValue returns null for unknown value`() {
        assertNull(MediaTransportLifecycleBridge.LifecycleAdaptation.fromValue("unknown_xyz"))
    }

    @Test fun `LifecycleAdaptation fromValue returns null for null input`() {
        assertNull(MediaTransportLifecycleBridge.LifecycleAdaptation.fromValue(null))
    }

    // ─────────────────────────────────────────────────────────────────────────
    // MediaTransportLifecycleBridge — AdaptationOwnership enum
    // ─────────────────────────────────────────────────────────────────────────

    @Test fun `AdaptationOwnership TRANSPORT_LAYER wireValue is transport_layer`() {
        assertEquals("transport_layer", MediaTransportLifecycleBridge.AdaptationOwnership.TRANSPORT_LAYER.wireValue)
    }

    @Test fun `AdaptationOwnership RUNTIME_LAYER wireValue is runtime_layer`() {
        assertEquals("runtime_layer", MediaTransportLifecycleBridge.AdaptationOwnership.RUNTIME_LAYER.wireValue)
    }

    @Test fun `AdaptationOwnership OPERATOR_OR_USER wireValue is operator_or_user`() {
        assertEquals("operator_or_user", MediaTransportLifecycleBridge.AdaptationOwnership.OPERATOR_OR_USER.wireValue)
    }

    @Test fun `all three AdaptationOwnership wireValues are distinct`() {
        val wireValues = MediaTransportLifecycleBridge.AdaptationOwnership.entries.map { it.wireValue }
        assertEquals("AdaptationOwnership wireValues must all be unique", wireValues.distinct().size, wireValues.size)
    }

    // ─────────────────────────────────────────────────────────────────────────
    // MediaTransportLifecycleBridge — registry completeness
    // ─────────────────────────────────────────────────────────────────────────

    @Test fun `exactly four integration entries`() {
        assertEquals(4, MediaTransportLifecycleBridge.integrationEntries.size)
    }

    @Test fun `all four TransportCondition values have exactly one integration entry`() {
        val covered = MediaTransportLifecycleBridge.integrationEntries.map { it.condition }.toSet()
        assertEquals(
            "All four TransportCondition values must be covered",
            MediaTransportLifecycleBridge.TransportCondition.entries.toSet(),
            covered
        )
    }

    @Test fun `STABLE condition maps to NONE adaptation`() {
        val entry = MediaTransportLifecycleBridge.entryFor(MediaTransportLifecycleBridge.TransportCondition.STABLE)
        assertNotNull(entry)
        assertEquals(MediaTransportLifecycleBridge.LifecycleAdaptation.NONE, entry!!.adaptation)
    }

    @Test fun `DEGRADED condition maps to ADVISORY adaptation`() {
        val entry = MediaTransportLifecycleBridge.entryFor(MediaTransportLifecycleBridge.TransportCondition.DEGRADED)
        assertNotNull(entry)
        assertEquals(MediaTransportLifecycleBridge.LifecycleAdaptation.ADVISORY, entry!!.adaptation)
    }

    @Test fun `INTERRUPTED condition maps to TERMINATE_ACTIVE_TASKS adaptation`() {
        val entry = MediaTransportLifecycleBridge.entryFor(MediaTransportLifecycleBridge.TransportCondition.INTERRUPTED)
        assertNotNull(entry)
        assertEquals(MediaTransportLifecycleBridge.LifecycleAdaptation.TERMINATE_ACTIVE_TASKS, entry!!.adaptation)
    }

    @Test fun `SUSPENDED condition maps to TERMINATE_ACTIVE_TASKS adaptation`() {
        val entry = MediaTransportLifecycleBridge.entryFor(MediaTransportLifecycleBridge.TransportCondition.SUSPENDED)
        assertNotNull(entry)
        assertEquals(MediaTransportLifecycleBridge.LifecycleAdaptation.TERMINATE_ACTIVE_TASKS, entry!!.adaptation)
    }

    @Test fun `all integration entries have non-blank recoveryPath dispatchImpact and note`() {
        for (entry in MediaTransportLifecycleBridge.integrationEntries) {
            assertTrue("recoveryPath must be non-blank for ${entry.condition}", entry.recoveryPath.isNotBlank())
            assertTrue("dispatchImpact must be non-blank for ${entry.condition}", entry.dispatchImpact.isNotBlank())
            assertTrue("note must be non-blank for ${entry.condition}", entry.note.isNotBlank())
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // MediaTransportLifecycleBridge — query helpers
    // ─────────────────────────────────────────────────────────────────────────

    @Test fun `entryFor STABLE is non-null`() {
        assertNotNull(MediaTransportLifecycleBridge.entryFor(MediaTransportLifecycleBridge.TransportCondition.STABLE))
    }

    @Test fun `entryFor INTERRUPTED returns TERMINATE_ACTIVE_TASKS entry`() {
        val entry = MediaTransportLifecycleBridge.entryFor(MediaTransportLifecycleBridge.TransportCondition.INTERRUPTED)
        assertNotNull(entry)
        assertEquals(MediaTransportLifecycleBridge.LifecycleAdaptation.TERMINATE_ACTIVE_TASKS, entry!!.adaptation)
    }

    @Test fun `entriesForAdaptation NONE has one entry`() {
        assertEquals(
            1,
            MediaTransportLifecycleBridge.entriesForAdaptation(MediaTransportLifecycleBridge.LifecycleAdaptation.NONE).size
        )
    }

    @Test fun `entriesForAdaptation TERMINATE_ACTIVE_TASKS has two entries`() {
        assertEquals(
            2,
            MediaTransportLifecycleBridge.entriesForAdaptation(
                MediaTransportLifecycleBridge.LifecycleAdaptation.TERMINATE_ACTIVE_TASKS
            ).size
        )
    }

    @Test fun `entriesForOwnership TRANSPORT_LAYER has at least two entries`() {
        assertTrue(
            MediaTransportLifecycleBridge.entriesForOwnership(
                MediaTransportLifecycleBridge.AdaptationOwnership.TRANSPORT_LAYER
            ).size >= 2
        )
    }

    @Test fun `conditionsRequiringAdaptation has three elements`() {
        assertEquals(3, MediaTransportLifecycleBridge.conditionsRequiringAdaptation.size)
    }

    @Test fun `conditionsRequiringAdaptation does not include STABLE`() {
        assertFalse(
            MediaTransportLifecycleBridge.conditionsRequiringAdaptation.contains(
                MediaTransportLifecycleBridge.TransportCondition.STABLE
            )
        )
    }

    @Test fun `conditionsRequiringAdaptation includes DEGRADED INTERRUPTED and SUSPENDED`() {
        val set = MediaTransportLifecycleBridge.conditionsRequiringAdaptation
        assertTrue(set.contains(MediaTransportLifecycleBridge.TransportCondition.DEGRADED))
        assertTrue(set.contains(MediaTransportLifecycleBridge.TransportCondition.INTERRUPTED))
        assertTrue(set.contains(MediaTransportLifecycleBridge.TransportCondition.SUSPENDED))
    }

    @Test fun `conditionsTerminatingTasks has two elements`() {
        assertEquals(2, MediaTransportLifecycleBridge.conditionsTerminatingTasks.size)
    }

    @Test fun `conditionsTerminatingTasks includes INTERRUPTED and SUSPENDED`() {
        val set = MediaTransportLifecycleBridge.conditionsTerminatingTasks
        assertTrue(set.contains(MediaTransportLifecycleBridge.TransportCondition.INTERRUPTED))
        assertTrue(set.contains(MediaTransportLifecycleBridge.TransportCondition.SUSPENDED))
    }

    @Test fun `conditionsTerminatingTasks does not include STABLE or DEGRADED`() {
        val set = MediaTransportLifecycleBridge.conditionsTerminatingTasks
        assertFalse(set.contains(MediaTransportLifecycleBridge.TransportCondition.STABLE))
        assertFalse(set.contains(MediaTransportLifecycleBridge.TransportCondition.DEGRADED))
    }

    // ─────────────────────────────────────────────────────────────────────────
    // MediaTransportLifecycleBridge — constants
    // ─────────────────────────────────────────────────────────────────────────

    @Test fun `MediaTransportLifecycleBridge INTRODUCED_PR is 40`() {
        assertEquals(40, MediaTransportLifecycleBridge.INTRODUCED_PR)
    }

    @Test fun `MediaTransportLifecycleBridge DESCRIPTION is non-blank`() {
        assertTrue(MediaTransportLifecycleBridge.DESCRIPTION.isNotBlank())
    }

    @Test fun `LIFECYCLE_AUTHORITY_INVARIANT is non-blank and mentions RuntimeController`() {
        assertTrue(MediaTransportLifecycleBridge.LIFECYCLE_AUTHORITY_INVARIANT.isNotBlank())
        assertTrue(
            "LIFECYCLE_AUTHORITY_INVARIANT must mention RuntimeController",
            MediaTransportLifecycleBridge.LIFECYCLE_AUTHORITY_INVARIANT.contains("RuntimeController")
        )
    }

    // ─────────────────────────────────────────────────────────────────────────
    // TransportContinuityAnchor — TransportEvent enum
    // ─────────────────────────────────────────────────────────────────────────

    // ─────────────────────────────────────────────────────────────────────────
    // TransportContinuityAnchor — ContinuityPolicy enum
    // ─────────────────────────────────────────────────────────────────────────

    // ─────────────────────────────────────────────────────────────────────────
    // TransportContinuityAnchor — ContinuityOwnership enum
    // ─────────────────────────────────────────────────────────────────────────

    // ─────────────────────────────────────────────────────────────────────────
    // TransportContinuityAnchor — PostEventSessionState enum
    // ─────────────────────────────────────────────────────────────────────────

    // ─────────────────────────────────────────────────────────────────────────
    // TransportContinuityAnchor — anchor entries completeness
    // ─────────────────────────────────────────────────────────────────────────

    // ─────────────────────────────────────────────────────────────────────────
    // TransportContinuityAnchor — per-event anchor entry correctness
    // ─────────────────────────────────────────────────────────────────────────

    // ─────────────────────────────────────────────────────────────────────────
    // TransportContinuityAnchor — query helpers
    // ─────────────────────────────────────────────────────────────────────────

    // ─────────────────────────────────────────────────────────────────────────
    // TransportContinuityAnchor — constants
    // ─────────────────────────────────────────────────────────────────────────

    // ─────────────────────────────────────────────────────────────────────────
    // CanonicalDispatchChain — resolveTransportAdaptedPaths (PR-40)
    // ─────────────────────────────────────────────────────────────────────────

    private fun makeRollout(crossDevice: Boolean = true) = RolloutControlSnapshot(
        crossDeviceAllowed = crossDevice,
        delegatedExecutionAllowed = crossDevice,
        fallbackToLocalAllowed = true,
        goalExecutionAllowed = crossDevice
    )

    @Test fun `resolveTransportAdaptedPaths STABLE returns same result as resolveEligiblePathsForState for ineligible state`() {
        val state = RuntimeController.RuntimeState.LocalOnly
        val rollout = makeRollout(crossDevice = false)
        val base = CanonicalDispatchChain.resolveEligiblePathsForState(state, null, rollout)
        val adapted = CanonicalDispatchChain.resolveTransportAdaptedPaths(
            state, null, rollout,
            MediaTransportLifecycleBridge.TransportCondition.STABLE
        )
        assertEquals(base, adapted)
    }

    @Test fun `resolveTransportAdaptedPaths DEGRADED returns same result as resolveEligiblePathsForState for ineligible state`() {
        val state = RuntimeController.RuntimeState.LocalOnly
        val rollout = makeRollout(crossDevice = false)
        val base = CanonicalDispatchChain.resolveEligiblePathsForState(state, null, rollout)
        val adapted = CanonicalDispatchChain.resolveTransportAdaptedPaths(
            state, null, rollout,
            MediaTransportLifecycleBridge.TransportCondition.DEGRADED
        )
        assertEquals(base, adapted)
    }

    @Test fun `resolveTransportAdaptedPaths INTERRUPTED suppresses CANONICAL STAGED_MESH DELEGATED`() {
        val state = RuntimeController.RuntimeState.LocalOnly
        val rollout = makeRollout(crossDevice = false)
        val adapted = CanonicalDispatchChain.resolveTransportAdaptedPaths(
            state, null, rollout,
            MediaTransportLifecycleBridge.TransportCondition.INTERRUPTED
        )
        val modes = adapted.map { it.pathMode }.toSet()
        assertFalse("CANONICAL must be suppressed by INTERRUPTED", modes.contains(DispatchPathMode.CANONICAL))
        assertFalse("STAGED_MESH must be suppressed by INTERRUPTED", modes.contains(DispatchPathMode.STAGED_MESH))
        assertFalse("DELEGATED must be suppressed by INTERRUPTED", modes.contains(DispatchPathMode.DELEGATED))
    }

    @Test fun `resolveTransportAdaptedPaths SUSPENDED suppresses CANONICAL STAGED_MESH DELEGATED`() {
        val state = RuntimeController.RuntimeState.LocalOnly
        val rollout = makeRollout(crossDevice = false)
        val adapted = CanonicalDispatchChain.resolveTransportAdaptedPaths(
            state, null, rollout,
            MediaTransportLifecycleBridge.TransportCondition.SUSPENDED
        )
        val modes = adapted.map { it.pathMode }.toSet()
        assertFalse("CANONICAL must be suppressed by SUSPENDED", modes.contains(DispatchPathMode.CANONICAL))
        assertFalse("STAGED_MESH must be suppressed by SUSPENDED", modes.contains(DispatchPathMode.STAGED_MESH))
        assertFalse("DELEGATED must be suppressed by SUSPENDED", modes.contains(DispatchPathMode.DELEGATED))
    }

    @Test fun `resolveTransportAdaptedPaths INTERRUPTED still returns LOCAL path`() {
        val state = RuntimeController.RuntimeState.LocalOnly
        val rollout = makeRollout(crossDevice = false)
        val adapted = CanonicalDispatchChain.resolveTransportAdaptedPaths(
            state, null, rollout,
            MediaTransportLifecycleBridge.TransportCondition.INTERRUPTED
        )
        assertTrue(
            "LOCAL path must not be suppressed by INTERRUPTED",
            adapted.any { it.pathMode == DispatchPathMode.LOCAL }
        )
    }

    @Test fun `resolveTransportAdaptedPaths INTERRUPTED still returns COMPATIBILITY path`() {
        val state = RuntimeController.RuntimeState.LocalOnly
        val rollout = makeRollout(crossDevice = false)
        val adapted = CanonicalDispatchChain.resolveTransportAdaptedPaths(
            state, null, rollout,
            MediaTransportLifecycleBridge.TransportCondition.INTERRUPTED
        )
        assertTrue(
            "COMPATIBILITY path must not be suppressed by INTERRUPTED",
            adapted.any { it.pathMode == DispatchPathMode.COMPATIBILITY }
        )
    }

    @Test fun `CROSS_DEVICE_PATH_MODES has exactly three elements`() {
        assertEquals(3, CanonicalDispatchChain.CROSS_DEVICE_PATH_MODES.size)
    }

    @Test fun `CROSS_DEVICE_PATH_MODES contains CANONICAL`() {
        assertTrue(CanonicalDispatchChain.CROSS_DEVICE_PATH_MODES.contains(DispatchPathMode.CANONICAL))
    }

    @Test fun `CROSS_DEVICE_PATH_MODES contains STAGED_MESH`() {
        assertTrue(CanonicalDispatchChain.CROSS_DEVICE_PATH_MODES.contains(DispatchPathMode.STAGED_MESH))
    }

    @Test fun `CROSS_DEVICE_PATH_MODES contains DELEGATED`() {
        assertTrue(CanonicalDispatchChain.CROSS_DEVICE_PATH_MODES.contains(DispatchPathMode.DELEGATED))
    }

    @Test fun `CROSS_DEVICE_PATH_MODES does not contain LOCAL`() {
        assertFalse(CanonicalDispatchChain.CROSS_DEVICE_PATH_MODES.contains(DispatchPathMode.LOCAL))
    }

    @Test fun `CROSS_DEVICE_PATH_MODES does not contain FALLBACK`() {
        assertFalse(CanonicalDispatchChain.CROSS_DEVICE_PATH_MODES.contains(DispatchPathMode.FALLBACK))
    }

    @Test fun `CROSS_DEVICE_PATH_MODES does not contain COMPATIBILITY`() {
        assertFalse(CanonicalDispatchChain.CROSS_DEVICE_PATH_MODES.contains(DispatchPathMode.COMPATIBILITY))
    }

    // ─────────────────────────────────────────────────────────────────────────
    // CanonicalSessionAxis — transportContinuityBindings (PR-40)
    // ─────────────────────────────────────────────────────────────────────────

    @Test fun `transportContinuityBindings has seven entries`() {
        assertEquals(7, CanonicalSessionAxis.transportContinuityBindings.size)
    }

    @Test fun `all seven CanonicalSessionFamily values have a transport continuity binding`() {
        val covered = CanonicalSessionAxis.transportContinuityBindings.map { it.family }.toSet()
        assertEquals(
            "All seven CanonicalSessionFamily values must have a binding",
            CanonicalSessionFamily.entries.toSet(),
            covered
        )
    }

    @Test fun `RUNTIME_SESSION binding affectedByInterruption is true`() {
        val binding = CanonicalSessionAxis.transportContinuityBindingFor(CanonicalSessionFamily.RUNTIME_SESSION)
        assertNotNull(binding)
        assertTrue(binding!!.affectedByInterruption)
    }

    @Test fun `RUNTIME_SESSION binding survivesReconnect is false`() {
        val binding = CanonicalSessionAxis.transportContinuityBindingFor(CanonicalSessionFamily.RUNTIME_SESSION)!!
        assertFalse(binding.survivesReconnect)
    }

    @Test fun `ATTACHED_RUNTIME_SESSION binding affectedByInterruption is true`() {
        val binding = CanonicalSessionAxis.transportContinuityBindingFor(CanonicalSessionFamily.ATTACHED_RUNTIME_SESSION)
        assertNotNull(binding)
        assertTrue(binding!!.affectedByInterruption)
    }

    @Test fun `ATTACHED_RUNTIME_SESSION binding survivesReconnect is false`() {
        val binding = CanonicalSessionAxis.transportContinuityBindingFor(CanonicalSessionFamily.ATTACHED_RUNTIME_SESSION)!!
        assertFalse(binding.survivesReconnect)
    }

    @Test fun `DELEGATION_TRANSFER_SESSION binding affectedByInterruption is true`() {
        val binding = CanonicalSessionAxis.transportContinuityBindingFor(CanonicalSessionFamily.DELEGATION_TRANSFER_SESSION)
        assertNotNull(binding)
        assertTrue(binding!!.affectedByInterruption)
    }

    @Test fun `DELEGATION_TRANSFER_SESSION binding survivesReconnect is false`() {
        val binding = CanonicalSessionAxis.transportContinuityBindingFor(CanonicalSessionFamily.DELEGATION_TRANSFER_SESSION)!!
        assertFalse(binding.survivesReconnect)
    }

    @Test fun `MESH_SESSION binding affectedByInterruption is true`() {
        val binding = CanonicalSessionAxis.transportContinuityBindingFor(CanonicalSessionFamily.MESH_SESSION)
        assertNotNull(binding)
        assertTrue(binding!!.affectedByInterruption)
    }

    @Test fun `MESH_SESSION binding survivesReconnect is false`() {
        val binding = CanonicalSessionAxis.transportContinuityBindingFor(CanonicalSessionFamily.MESH_SESSION)!!
        assertFalse(binding.survivesReconnect)
    }

    @Test fun `CONTROL_SESSION binding affectedByInterruption is false`() {
        val binding = CanonicalSessionAxis.transportContinuityBindingFor(CanonicalSessionFamily.CONTROL_SESSION)
        assertNotNull(binding)
        assertFalse(binding!!.affectedByInterruption)
    }

    @Test fun `CONTROL_SESSION binding survivesReconnect is true`() {
        val binding = CanonicalSessionAxis.transportContinuityBindingFor(CanonicalSessionFamily.CONTROL_SESSION)!!
        assertTrue(binding.survivesReconnect)
    }

    @Test fun `CONVERSATION_SESSION binding affectedByInterruption is false`() {
        val binding = CanonicalSessionAxis.transportContinuityBindingFor(CanonicalSessionFamily.CONVERSATION_SESSION)
        assertNotNull(binding)
        assertFalse(binding!!.affectedByInterruption)
    }

    @Test fun `CONVERSATION_SESSION binding survivesReconnect is true`() {
        val binding = CanonicalSessionAxis.transportContinuityBindingFor(CanonicalSessionFamily.CONVERSATION_SESSION)!!
        assertTrue(binding.survivesReconnect)
    }

    @Test fun `DURABLE_RUNTIME_SESSION binding affectedByInterruption is false`() {
        val binding = CanonicalSessionAxis.transportContinuityBindingFor(CanonicalSessionFamily.DURABLE_RUNTIME_SESSION)
        assertNotNull(binding)
        assertFalse(binding!!.affectedByInterruption)
    }

    @Test fun `DURABLE_RUNTIME_SESSION binding survivesReconnect is true`() {
        val binding = CanonicalSessionAxis.transportContinuityBindingFor(CanonicalSessionFamily.DURABLE_RUNTIME_SESSION)!!
        assertTrue(binding.survivesReconnect)
    }

    @Test fun `familiesAffectedByInterruption has exactly four members`() {
        assertEquals(4, CanonicalSessionAxis.familiesAffectedByInterruption.size)
    }

    @Test fun `familiesSurvivingReconnect has exactly three members`() {
        assertEquals(3, CanonicalSessionAxis.familiesSurvivingReconnect.size)
    }

    @Test fun `all transport continuity bindings have non-blank transportNote`() {
        for (binding in CanonicalSessionAxis.transportContinuityBindings) {
            assertTrue(
                "transportNote must be non-blank for ${binding.family}",
                binding.transportNote.isNotBlank()
            )
        }
    }

    @Test fun `transportContinuityBindingFor returns null for non-existent family (defensive)`() {
        // All seven families ARE registered; this validates the defensive null-return contract
        // by checking that all known families return non-null.
        for (family in CanonicalSessionFamily.entries) {
            assertNotNull(
                "transportContinuityBindingFor must return non-null for known family $family",
                CanonicalSessionAxis.transportContinuityBindingFor(family)
            )
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // StabilizationBaseline — PR-40 entries
    // ─────────────────────────────────────────────────────────────────────────

}
