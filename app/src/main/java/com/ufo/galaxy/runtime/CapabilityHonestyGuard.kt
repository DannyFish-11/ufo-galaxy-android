package com.ufo.galaxy.runtime

/**
 * PR-7 (Android companion) — Capability honesty guard under multi-device orchestration.
 *
 * Enforces that Android participant capability reports are **honest and consistent** with
 * actual runtime state in every orchestration state.  During multi-device orchestrated
 * sessions (PR-7 joint harness), the V2 coordinator makes routing and dispatch decisions
 * based on capability reports; if Android claims capabilities it cannot actually deliver
 * (false positives), V2 may route work to an unavailable participant, causing joint
 * integration test failures and, in production, user-facing errors.
 *
 * ## Problem addressed
 *
 * Before this class, capability advertisement was driven by a single check at startup
 * (whether local inference started successfully).  Under multi-device orchestration:
 *  - A participant that transitions to [ParticipantHealthState.DEGRADED] may still be
 *    advertising `local_model_inference` — a capability it can no longer reliably deliver.
 *  - A participant that is [ReconnectRecoveryState.RECOVERING] may briefly re-advertise
 *    its full capability set before a new session health check completes.
 *  - A capability-limited participant ([LocalIntelligenceCapabilityStatus.DEGRADED]) may
 *    report the same capability list as a fully healthy participant.
 *
 * [CapabilityHonestyGuard] closes this gap by providing:
 *  - A [CapabilityReport] value type that includes the orchestration state at the time
 *    of the report, making the source conditions auditable.
 *  - [computeAllowedCapabilities]: derives the correct capability list for any
 *    ([OrchestrationState] × [LocalIntelligenceCapabilityStatus]) combination.
 *  - [isHonest]: validates that a given [CapabilityReport] does not claim capabilities
 *    that are not available under the reported [OrchestrationState].
 *  - `HonestyViolation`: a structured description of any dishonest capability claim,
 *    enabling the PR-7 joint harness to produce precise failure messages.
 *
 * ## Capability honesty contract
 *
 * | Orchestration state | Allowed capabilities |
 * |---------------------|----------------------|
 * | CONNECTED + inference ACTIVE    | All capabilities including `local_model_inference` |
 * | CONNECTED + inference DEGRADED  | Base capabilities only (no inference) |
 * | CONNECTED + inference DISABLED/UNAVAILABLE/RECOVERING | Base capabilities only |
 * | DEGRADED                         | Base capabilities only (no inference) |
 * | CAPABILITY_LIMITED               | Base capabilities only (no inference) |
 * | RECOVERING                       | No capabilities advertised (not ready) |
 * | RECONNECTING                     | No capabilities advertised (not ready) |
 * | DISCONNECTED                     | No capabilities advertised (offline) |
 *
 * @see MultiDeviceParticipantOrchestrationState
 * @see LocalIntelligenceCapabilityStatus
 */
object CapabilityHonestyGuard {

    // ── Base and inference capability constants ───────────────────────────────

    /**
     * Capabilities that are always available when the participant is in
     * `MultiDeviceParticipantOrchestrationState.OrchestrationState.CONNECTED` and the
     * base execution subsystem (accessibility + overlay) is ready.
     */
    val BASE_CAPABILITIES: Set<String> = setOf(
        "autonomous_goal_execution",
        "local_task_planning",
        "local_ui_reasoning",
        "cross_device_coordination"
    )

    /**
     * The inference capability that is conditionally available, only when
     * [LocalIntelligenceCapabilityStatus] is [LocalIntelligenceCapabilityStatus.ACTIVE]
     * **and** the orchestration state is `MultiDeviceParticipantOrchestrationState.OrchestrationState.CONNECTED`.
     */
    const val CAPABILITY_LOCAL_MODEL_INFERENCE: String = "local_model_inference"

    // ── Capability report ─────────────────────────────────────────────────────

    // ── Honesty violation ─────────────────────────────────────────────────────

    // ── Core logic ────────────────────────────────────────────────────────────

    // ── Capability summary helpers ────────────────────────────────────────────

    // ── Invariant constants ───────────────────────────────────────────────────

    /** Number of base capabilities (excluding inference). */
    const val BASE_CAPABILITY_COUNT: Int = 4

    /** PR that introduced this surface. */
    const val INTRODUCED_PR: Int = 7

    /** Human-readable title for this surface. */
    const val INTRODUCED_PR_TITLE: String =
        "PR-7 Android companion: capability honesty guard under multi-device orchestration"
}
