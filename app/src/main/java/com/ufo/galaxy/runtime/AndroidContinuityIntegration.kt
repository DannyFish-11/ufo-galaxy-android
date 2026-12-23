package com.ufo.galaxy.runtime

/**
 * PR-3 (Android) — Android-side continuity integration skeleton for delegated runtime
 * attach / re-attach / resume decision making.
 *
 * [AndroidContinuityIntegration] is the unified Android-side entry point for all
 * delegated runtime continuity decisions.  It closes the gap where continuity behaviour
 * was previously scattered across attached session restoration, local execution context,
 * receiver rebind, loop recovery, and takeover recovery paths.
 *
 * ## Design intent
 *
 * Before PR-3 Android was a passive receiver: it executed whatever the V2 dispatcher
 * sent, with continuity checks spread across:
 *  - [com.ufo.galaxy.runtime.RuntimeController] — session-level attach / detach
 *  - [com.ufo.galaxy.agent.DelegatedRuntimeReceiver] — receipt gate
 *  - `runtime.DelegatedFlowContinuityRecord` — durable persistence (PR-2)
 *  - [ContinuityRecoveryContext] — recovery-participant vocabulary (PR-F)
 *
 * [AndroidContinuityIntegration] unifies these dispersed check points into a single
 * **continuity-aware coordination layer** that:
 *
 *  1. **Evaluates the attach intent** for every attach/re-attach event, classifying it
 *     as a `AttachIntentKind` and producing a `ContinuityDecision` (fresh_attach vs.
 *     continuity_resume vs. identity-rejected etc.).
 *  2. **Rehydrates the local execution context** from the durable
 *     `DelegatedFlowContinuityRecord` when prior state is available, producing a
 *     `LocalExecutionContextSnapshot` that can be forwarded to V2 on re-attach.
 *  3. **Validates runtime identity** at receipt time, rejecting envelopes whose
 *     attached session identifier does not match the current active session
 *     (stale-identity guard).
 *  4. **Suppresses duplicate local signal/result emission** via a lightweight in-memory
 *     seen-set keyed on [com.ufo.galaxy.runtime.DelegatedExecutionSignal.signalId].
 *     This complements the per-execution [EmittedSignalLedger] (PR-18) with a
 *     cross-execution idempotency guard for reconnect / rebind scenarios.
 *
 * ## Integration points
 *
 * [AndroidContinuityIntegration] does not own execution — it is a decision-making and
 * context-resolution component.  Callers must wire it into the following components:
 *
 * | Integration point                | How to integrate                                             |
 * |----------------------------------|--------------------------------------------------------------|
 * | [INTEGRATION_RECEIVER]           | Call [evaluateAttachIntent] before [com.ufo.galaxy.agent.DelegatedRuntimeReceiver.receive]. |
 * | [INTEGRATION_UNIT]               | Pass the session from `ContinuityDecision` to the receiver.  |
 * | [INTEGRATION_ACTIVATION_RECORD]  | Use [validateRuntimeIdentity] when checking inbound unit identity. |
 * | [INTEGRATION_PIPELINE]           | Check `ContinuityDecision.kind` before entering the pipeline; skip fresh pipeline init for CONTINUITY_RESUME. |
 * | [INTEGRATION_LOOP_CONTROLLER]    | Check `ContinuityDecision.kind` before entering the loop; propagate recovered context. |
 * | [INTEGRATION_TAKEOVER_EXECUTOR]  | Use [suppressDuplicateLocalEmit] after every signal emission.  |
 * | [INTEGRATION_COLLABORATION_AGENT]| Check `ContinuityDecision.kind` before subtask dispatch.      |
 *
 * ## Android-side continuity semantics
 *
 * The five canonical Android-side continuity semantics established by this class:
 *
 * | Semantic                        | Constant                            | Description                           |
 * |---------------------------------|-------------------------------------|---------------------------------------|
 * | Fresh attach                    | [SEMANTIC_FRESH_ATTACH]             | No prior continuity context; Android starts a new execution era. |
 * | Continuity resume               | [SEMANTIC_CONTINUITY_RESUME]        | Prior continuity context available; Android presents it to V2 for coordination. |
 * | Rehydrate local context         | [SEMANTIC_REHYDRATE_LOCAL_CONTEXT]  | Android loads persisted `DelegatedFlowContinuityRecord` into a `LocalExecutionContextSnapshot`. |
 * | Reject stale runtime identity   | [SEMANTIC_REJECT_STALE_IDENTITY]    | Inbound unit carries a session ID that does not match the current active session. |
 * | Suppress duplicate local emit   | [SEMANTIC_SUPPRESS_DUPLICATE_EMIT]  | Signal/result already emitted in this era; suppress re-emission. |
 *
 * ## V2 continuity contract alignment
 *
 * The `AttachIntentKind` enum values are named to align with the V2 continuity contract
 * scenario vocabulary:
 *  - `AttachIntentKind.FRESH_ATTACH` → V2 "fresh attach"
 *  - `AttachIntentKind.CONTINUITY_RESUME` → V2 "transport reconnect" or "continuity resume"
 *  - `AttachIntentKind.PROCESS_RECREATION_REATTACH` → V2 "process recreation re-attach"
 *  - `AttachIntentKind.TRANSPORT_RECONNECT` → V2 "transport reconnect"
 *  - `AttachIntentKind.RECEIVER_PIPELINE_REBIND` → V2 "receiver / pipeline rebind"
 *
 * ## Extension points
 *
 * The following extension seams are reserved for future replay / resume / truth alignment
 * / operator diagnostics work:
 *  - [evaluateAttachIntent] may be extended to return richer replay intent metadata.
 *  - [rehydrateLocalContext] is the seam for injecting a live persistence store reference.
 *  - [suppressDuplicateLocalEmit] may be backed by a durable store in a future PR to
 *    survive process recreation.
 *
 * ## Thread safety
 *
 * [suppressDuplicateLocalEmit] and [markLocalEmitSeen] use a [synchronized] block on the
 * internal seen-set.  All other methods are pure functions with no shared mutable state.
 */
class AndroidContinuityIntegration {

    // ── Internal state ────────────────────────────────────────────────────────

    /**
     * In-memory seen-set of signal IDs that have been emitted in the current era.
     *
     * Keyed on [com.ufo.galaxy.runtime.DelegatedExecutionSignal.signalId] (UUID string).
     * This set is process-scoped: it is cleared on process recreation.  A future PR may
     * back it with `DelegatedFlowContinuityRecord` to survive process kills.
     */
    private val _emittedSignalIds: MutableSet<String> = mutableSetOf()

    // ── AttachIntentKind ──────────────────────────────────────────────────────

    // ── ContinuityDecision ────────────────────────────────────────────────────

    // ── IdentityValidationResult ──────────────────────────────────────────────

    /**
     * Result of a [validateRuntimeIdentity] call.
     */
    sealed class IdentityValidationResult {

        /** The runtime identity is valid for the current session. */
        object Valid : IdentityValidationResult()

        /**
         * The runtime identity is stale: the inbound session ID does not match the
         * current active session.
         *
         * @property expectedSessionId The session ID currently active on Android.
         * @property receivedSessionId The session ID in the inbound envelope / unit.
         */
        data class StaleIdentity(
            val expectedSessionId: String,
            val receivedSessionId: String
        ) : IdentityValidationResult()

        /**
         * No active session is present; the runtime identity cannot be validated.
         */
        object NoActiveSession : IdentityValidationResult()
    }

    sealed class TakeoverRecoveryAuthorityResult {
        object Valid : TakeoverRecoveryAuthorityResult()
        data class Rejected(val reason: String) : TakeoverRecoveryAuthorityResult()
    }

    enum class ContinuityDisposition(val wireValue: String) {
        RESUME("resume"),
        REPLAY("replay"),
        RESTART("restart"),
        DUPLICATE("duplicate"),
        STALE_RESULT("stale_result"),
        RESUMED_CLOSURE("resumed_closure"),
        ATTACHMENT_ONLY_RECOVERY("attachment_only_recovery");

        companion object {
            fun fromWireValue(value: String?): ContinuityDisposition? =
                entries.firstOrNull { it.wireValue == value }
        }
    }

    enum class ContinuityGovernanceAction(val wireValue: String) {
        ALLOW_RESUME("allow_resume"),
        ALLOW_REPLAY("allow_replay"),
        START_FRESH("start_fresh"),
        DROP_DUPLICATE("drop_duplicate"),
        REJECT_STALE("reject_stale"),
        REQUIRE_V2_REVALIDATION("require_v2_revalidation");

        companion object {
            fun fromWireValue(value: String?): ContinuityGovernanceAction? =
                entries.firstOrNull { it.wireValue == value }
        }
    }

    // ── Core API ──────────────────────────────────────────────────────────────

    /**
     * Validates the runtime identity of an inbound [com.ufo.galaxy.agent.DelegatedRuntimeUnit]
     * against the current active session.
     *
     * This is the canonical entry point for the [SEMANTIC_REJECT_STALE_IDENTITY] check.  A
     * unit whose [com.ufo.galaxy.agent.DelegatedRuntimeUnit.attachedSessionId] does not match
     * the current [AttachedRuntimeSession.sessionId] MUST be rejected before execution begins.
     *
     * ## Decision logic
     *
     * 1. If [activeSession] is null → [IdentityValidationResult.NoActiveSession].
     * 2. If [unitAttachedSessionId] matches [activeSession.sessionId] →
     *    [IdentityValidationResult.Valid].
     * 3. Otherwise → [IdentityValidationResult.StaleIdentity].
     *
     * @param unitAttachedSessionId  The [com.ufo.galaxy.agent.DelegatedRuntimeUnit.attachedSessionId]
     *                               of the unit being validated.
     * @param activeSession          The current [AttachedRuntimeSession]; null when no session
     *                               is active.
     * @return [IdentityValidationResult] indicating whether the identity is valid, stale, or
     *         unverifiable.
     */
    fun validateRuntimeIdentity(
        unitAttachedSessionId: String,
        activeSession: AttachedRuntimeSession?
    ): IdentityValidationResult {
        if (activeSession == null) {
            return IdentityValidationResult.NoActiveSession
        }
        return if (unitAttachedSessionId == activeSession.sessionId) {
            IdentityValidationResult.Valid
        } else {
            IdentityValidationResult.StaleIdentity(
                expectedSessionId = activeSession.sessionId,
                receivedSessionId = unitAttachedSessionId
            )
        }
    }

    /**
     * Validates explicit V2 takeover recovery authority hints against Android's current
     * attached-session and durable-session authority.
     *
     * Legacy non-recovery takeover requests may omit these hints.  Recovery dispatches
     * (`is_resumable`, `interruption_reason`, or non-empty `recovery_context`) must carry
     * enough authority metadata for Android to reject stale post-reconnect recovery work.
     */
    fun validateTakeoverRecoveryAuthority(
        recoveryContext: Map<String, String>,
        activeSession: AttachedRuntimeSession?,
        durableSession: DurableSessionContinuityRecord?,
        isRecoveryDispatch: Boolean
    ): TakeoverRecoveryAuthorityResult {
        val expectedAttachedSessionId = recoveryContext[KEY_RECOVERY_ATTACHED_SESSION_ID]
        val expectedDurableSessionId = recoveryContext[KEY_RECOVERY_DURABLE_SESSION_ID]
        val expectedEpoch = recoveryContext[KEY_RECOVERY_SESSION_CONTINUITY_EPOCH]?.toIntOrNull()

        val hasAuthorityHints = !expectedAttachedSessionId.isNullOrBlank() ||
            !expectedDurableSessionId.isNullOrBlank() ||
            expectedEpoch != null

        if (!isRecoveryDispatch && !hasAuthorityHints) {
            return TakeoverRecoveryAuthorityResult.Valid
        }
        if (isRecoveryDispatch && !hasAuthorityHints) {
            return TakeoverRecoveryAuthorityResult.Rejected(REASON_MISSING_TAKEOVER_RECOVERY_AUTHORITY)
        }
        if (activeSession == null) {
            return TakeoverRecoveryAuthorityResult.Rejected(REASON_NO_ACTIVE_SESSION)
        }
        if (!expectedAttachedSessionId.isNullOrBlank() &&
            expectedAttachedSessionId != activeSession.sessionId
        ) {
            return TakeoverRecoveryAuthorityResult.Rejected(REASON_STALE_TAKEOVER_ATTACHED_SESSION)
        }
        if (!expectedDurableSessionId.isNullOrBlank()) {
            if (durableSession == null) {
                return TakeoverRecoveryAuthorityResult.Rejected(REASON_NO_DURABLE_SESSION)
            }
            if (expectedDurableSessionId != durableSession.durableSessionId) {
                return TakeoverRecoveryAuthorityResult.Rejected(REASON_STALE_TAKEOVER_DURABLE_SESSION)
            }
        }
        if (expectedEpoch != null) {
            if (durableSession == null) {
                return TakeoverRecoveryAuthorityResult.Rejected(REASON_NO_DURABLE_SESSION)
            }
            if (expectedEpoch != durableSession.sessionContinuityEpoch) {
                return TakeoverRecoveryAuthorityResult.Rejected(REASON_STALE_TAKEOVER_EPOCH)
            }
        }
        return TakeoverRecoveryAuthorityResult.Valid
    }

    /**
     * Returns `true` when the signal identified by [signalId] has already been seen in
     * this era and SHOULD be suppressed.
     *
     * This is the canonical entry point for the [SEMANTIC_SUPPRESS_DUPLICATE_EMIT] guard.
     * It complements the per-execution [EmittedSignalLedger] with a cross-execution
     * idempotency guard for reconnect / rebind scenarios where the same signal might be
     * emitted more than once (e.g. after a transport reconnect where a previous send was
     * not confirmed).
     *
     * **Usage pattern:**
     * ```kotlin
     * if (continuityIntegration.suppressDuplicateLocalEmit(signal.signalId)) {
     *     // suppress — already emitted in this era
     * } else {
     *     continuityIntegration.markLocalEmitSeen(signal.signalId)
     *     signalSink.onSignal(signal)
     * }
     * ```
     *
     * @param signalId The [com.ufo.galaxy.runtime.DelegatedExecutionSignal.signalId] to check.
     * @return `true` when [signalId] is already in the seen-set (suppress); `false` otherwise.
     */
    fun suppressDuplicateLocalEmit(signalId: String): Boolean {
        synchronized(_emittedSignalIds) {
            return _emittedSignalIds.contains(signalId)
        }
    }

    /**
     * Records [signalId] as seen in the local emit seen-set.
     *
     * Call this immediately **before** (or immediately after) emitting a signal via the
     * [com.ufo.galaxy.runtime.DelegatedExecutionSignalSink] so that subsequent
     * [suppressDuplicateLocalEmit] calls for the same [signalId] return `true`.
     *
     * @param signalId The [com.ufo.galaxy.runtime.DelegatedExecutionSignal.signalId] to record.
     */
    fun markLocalEmitSeen(signalId: String) {
        synchronized(_emittedSignalIds) {
            _emittedSignalIds.add(signalId)
        }
    }

    /**
     * Clears the local emit seen-set.
     *
     * Call this when a new execution era begins (e.g. after a session invalidation or an
     * explicit stop/restart) so that signal IDs from a prior era are not mistakenly
     * suppressed in the new era.
     */
    fun clearEmitSeenSet() {
        synchronized(_emittedSignalIds) {
            _emittedSignalIds.clear()
        }
    }

    /**
     * Returns the number of signal IDs currently tracked in the local emit seen-set.
     *
     * Exposed for diagnostic and test inspection; callers MUST NOT use this count to make
     * continuity or suppression decisions.
     */
    val emitSeenCount: Int
        get() = synchronized(_emittedSignalIds) { _emittedSignalIds.size }

    // ── Companion — constants ─────────────────────────────────────────────────

    companion object {

        // ── Android-side continuity semantic constants ────────────────────────

        /**
         * Canonical wire value for the "fresh attach" semantic.
         *
         * Android is attaching for the first time (or after a clean state reset).
         * No prior continuity context is available.  A new execution era begins.
         *
         * V2 contract alignment: "fresh attach".
         */
        const val SEMANTIC_FRESH_ATTACH = "fresh_attach"

        /**
         * Canonical wire value for the "continuity resume" semantic.
         *
         * Android is re-attaching with prior continuity context available.  The
         * `LocalExecutionContextSnapshot` is forwarded to V2, which decides whether
         * to restore, replay, or start fresh.
         *
         * V2 contract alignment: "continuity resume".
         */
        const val SEMANTIC_CONTINUITY_RESUME = "continuity_resume"

        /**
         * Canonical wire value for the "rehydrate local context" semantic.
         *
         * Android loads the persisted `DelegatedFlowContinuityRecord` and converts it
         * to a `LocalExecutionContextSnapshot` for V2 correlation on re-attach.
         *
         * V2 contract alignment: "process recreation re-attach" / "local context rehydrate".
         */
        const val SEMANTIC_REHYDRATE_LOCAL_CONTEXT = "rehydrate_local_context"

        /**
         * Canonical wire value for the "reject stale runtime identity" semantic.
         *
         * Inbound unit or envelope carries a session ID that does not match the current
         * active session.  Android MUST NOT activate the unit.
         *
         * V2 contract alignment: "stale identity" rejection.
         */
        const val SEMANTIC_REJECT_STALE_IDENTITY = "reject_stale_runtime_identity"

        /**
         * Canonical wire value for the "suppress duplicate local emit" semantic.
         *
         * Signal or result has already been emitted in this era; suppress re-emission to
         * preserve host-side idempotency.
         *
         * V2 contract alignment: "duplicate signal" suppression.
         */
        const val SEMANTIC_SUPPRESS_DUPLICATE_EMIT = "suppress_duplicate_local_emit"

        const val KEY_RECOVERY_ATTACHED_SESSION_ID = "attached_session_id"
        const val KEY_RECOVERY_DURABLE_SESSION_ID = "durable_session_id"
        const val KEY_RECOVERY_SESSION_CONTINUITY_EPOCH = "session_continuity_epoch"

        const val REASON_MISSING_TAKEOVER_RECOVERY_AUTHORITY = "missing_takeover_recovery_authority"
        const val REASON_NO_ACTIVE_SESSION = "no_active_session"
        const val REASON_NO_DURABLE_SESSION = "no_durable_session"
        const val REASON_STALE_TAKEOVER_ATTACHED_SESSION = "stale_takeover_attached_session"
        const val REASON_STALE_TAKEOVER_DURABLE_SESSION = "stale_takeover_durable_session"
        const val REASON_STALE_TAKEOVER_EPOCH = "stale_takeover_epoch"

        // ── Integration point constants ───────────────────────────────────────

        /**
         * Integration point identifier for [com.ufo.galaxy.agent.DelegatedRuntimeReceiver].
         *
         * Callers should invoke [evaluateAttachIntent] before
         * [com.ufo.galaxy.agent.DelegatedRuntimeReceiver.receive] to determine the attach
         * scenario.
         */
        const val INTEGRATION_RECEIVER = "DelegatedRuntimeReceiver"

        /**
         * Integration point identifier for [com.ufo.galaxy.agent.DelegatedRuntimeUnit].
         *
         * Callers should invoke [validateRuntimeIdentity] using the unit's
         * [com.ufo.galaxy.agent.DelegatedRuntimeUnit.attachedSessionId] to detect stale units.
         */
        const val INTEGRATION_UNIT = "DelegatedRuntimeUnit"

        /**
         * Integration point identifier for [com.ufo.galaxy.runtime.DelegatedActivationRecord].
         *
         * The activation record is produced after [validateRuntimeIdentity] passes; its
         * [com.ufo.galaxy.runtime.DelegatedActivationRecord.attachedSessionId] should be
         * verified to match the current active session.
         */
        const val INTEGRATION_ACTIVATION_RECORD = "DelegatedActivationRecord"

        /**
         * Integration point identifier for [com.ufo.galaxy.agent.AutonomousExecutionPipeline].
         *
         * Callers should check `ContinuityDecision.kind` before entering the pipeline.
         * A `AttachIntentKind.CONTINUITY_RESUME` decision indicates that prior partial
         * results may be available in V2 for alignment.
         */
        const val INTEGRATION_PIPELINE = "AutonomousExecutionPipeline"

        /**
         * Integration point identifier for [com.ufo.galaxy.loop.LoopController].
         *
         * Callers should check `ContinuityDecision.kind` before entering the loop.
         * A `AttachIntentKind.PROCESS_RECREATION_REATTACH` or `AttachIntentKind.TRANSPORT_RECONNECT`
         * decision indicates that loop state was interrupted; V2 decides whether to resume.
         */
        const val INTEGRATION_LOOP_CONTROLLER = "LoopController"

        /**
         * Integration point identifier for [com.ufo.galaxy.agent.DelegatedTakeoverExecutor].
         *
         * Callers should invoke [suppressDuplicateLocalEmit] before each
         * [com.ufo.galaxy.runtime.DelegatedExecutionSignalSink.onSignal] call to prevent
         * duplicate ACK / PROGRESS / RESULT signals after a transport reconnect.
         */
        const val INTEGRATION_TAKEOVER_EXECUTOR = "DelegatedTakeoverExecutor"

        /**
         * Integration point identifier for [com.ufo.galaxy.agent.LocalCollaborationAgent].
         *
         * Callers should check `ContinuityDecision.kind` before dispatching parallel
         * subtasks.  A `AttachIntentKind.TRANSPORT_RECONNECT` or
         * `AttachIntentKind.RECEIVER_PIPELINE_REBIND` decision may indicate that the
         * subtask group needs V2 re-coordination rather than local restart.
         */
        const val INTEGRATION_COLLABORATION_AGENT = "LocalCollaborationAgent"

        // ── Rejection reason constants ────────────────────────────────────────

        /**
         * Human-readable rejection reason used in `ContinuityDecision.RejectStaleIdentity`
         * when the inbound unit's session ID does not match the current active session.
         */
        const val REASON_STALE_IDENTITY = "stale_runtime_identity"

        // ── PR designation ────────────────────────────────────────────────────

        /**
         * The PR designation for this continuity integration skeleton.
         */
        const val INTRODUCED_PR = 3

        /**
         * Human-readable description of this component's role.
         */
        const val DESCRIPTION =
            "Android-side continuity integration skeleton for delegated runtime " +
                "attach / re-attach / resume decision making."
    }
}
