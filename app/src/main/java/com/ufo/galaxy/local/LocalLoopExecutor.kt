package com.ufo.galaxy.local

import com.ufo.galaxy.history.SessionHistorySummary
import com.ufo.galaxy.loop.CarryOn
import com.ufo.galaxy.loop.LoopController
import com.ufo.galaxy.loop.LoopResult
import com.ufo.galaxy.loop.LoopStatus
import com.ufo.galaxy.observability.GalaxyLogger
import com.ufo.galaxy.runtime.SourceRuntimePosture
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Options controlling a single local loop execution request.
 *
 * @property instruction          Natural-language goal passed to the local loop.
 * @property maxSteps             Optional step-budget override. `null` uses the executor's default.
 * @property sourceRuntimePosture Canonical source-device participation posture for this
 *                                execution, aligned with the PR #533 / PR #106 posture contract.
 *                                Defaults to [SourceRuntimePosture.DEFAULT] (`"control_only"`)
 *                                so that UI-driven local tasks are always treated as
 *                                control-only unless the caller explicitly opts in to `join_runtime`.
 *                                Use [SourceRuntimePosture.fromValue] when setting this from an
 *                                inbound payload to guarantee safe unknown-value normalisation.
 */
data class LocalLoopOptions(
    val instruction: String,
    val maxSteps: Int? = null,
    val sourceRuntimePosture: String = SourceRuntimePosture.DEFAULT,
    val constraints: List<String> = emptyList(),
    /** 中心交来的整段目标的号;人在手机上说的为空。 */
    val taskId: String = "",
    /** 上次做到一半断了、现在接着做的那一笔。 */
    val resumed: CarryOn.Item? = null
)

/**
 * Structured result from a [LocalLoopExecutor.execute] call.
 *
 * Wraps [com.ufo.galaxy.loop.LoopResult] into a stable public type so that callers
 * (UI, tests, future components) do not depend on the internal [LoopController] model
 * directly.
 *
 * @property sessionId              Unique session identifier.
 * @property instruction            The goal that was executed.
 * @property status                 Outcome: [STATUS_SUCCESS], [STATUS_FAILED], [STATUS_CANCELLED],
 *                                  or [STATUS_DISABLED].
 * @property stepCount              Number of action steps executed.
 * @property stopReason             Machine-readable stop reason (echoed from [LoopController]).
 * @property error                  Human-readable error description, or `null` on success.
 * @property source_runtime_posture The source-device participation posture that was in effect
 *                                  when this result was produced.  Aligned with the PR #533 /
 *                                  PR #106 posture contract.  Null when the caller did not
 *                                  supply a posture (legacy paths).
 */
data class LocalLoopResult(
    val sessionId: String,
    val instruction: String,
    val status: String,
    val stepCount: Int,
    val stopReason: String?,
    val error: String?,
    val source_runtime_posture: String? = null,
    /** 对人说的话:本地对话的回答,或做完时模型说的结果;没有就是 null。 */
    val answer: String? = null
) {
    companion object {
        /** Execution completed successfully. */
        const val STATUS_SUCCESS = LoopController.STATUS_SUCCESS

        /** Execution failed (model error, step exhausted, etc.). */
        const val STATUS_FAILED = LoopController.STATUS_FAILED

        /** Execution was cancelled (remote task preemption, etc.). */
        const val STATUS_CANCELLED = LoopController.STATUS_CANCELLED

        /**
         * Execution was administratively disabled (e.g. posture gate blocked it, or the
         * cross-device runtime was inactive). Distinct from [STATUS_FAILED] so callers
         * can cleanly distinguish "device refused by policy" from "device tried and failed".
         */
        const val STATUS_DISABLED = "disabled"
    }

    /** True when this result represents a successful execution. */
    val isSuccess: Boolean get() = status == STATUS_SUCCESS

    /**
     * 做成了这件事有依据:模型看着屏幕宣布完成。计划的步骤走完了但没人看过结果
     * ([LoopController.STOP_PLAN_EXHAUSTED],没有模型时的简单动作)是 false —— 告诉人时要说清楚。
     */
    val isConfirmed: Boolean get() = isSuccess && stopReason != LoopController.STOP_PLAN_EXHAUSTED
}

/**
 * Canonical entrypoint for **UI/voice-driven** local loop execution.
 *
 * All user-facing task dispatch (from UI or voice input) passes through this interface.
 * Implementations decide which underlying execution pipeline to use (rich closed-loop or
 * canonical goal executor), while callers remain insulated from that detail.
 *
 * **Gateway goal execution is NOT routed through this interface.** Messages of type
 * `goal_execution` and `parallel_subtask` arrive over the WebSocket and are dispatched
 * exclusively through the canonical gateway path:
 * [com.ufo.galaxy.service.GalaxyConnectionService]
 *   → [com.ufo.galaxy.agent.AutonomousExecutionPipeline] (runtime + feature gates)
 *   → [com.ufo.galaxy.agent.LocalGoalExecutor.executeGoal]
 *
 * Keeping gateway execution outside this interface ensures the
 * [com.ufo.galaxy.agent.AutonomousExecutionPipeline] runtime gate
 * ([com.ufo.galaxy.data.AppSettings.crossDeviceEnabled]) and feature gate
 * ([com.ufo.galaxy.data.AppSettings.goalExecutionEnabled]) are never bypassed.
 */
interface LocalLoopExecutor {

    /**
     * Executes [options] through the local closed loop.
     *
     * Must be called from a coroutine; never from the main thread. The implementation
     * dispatches blocking work on [kotlinx.coroutines.Dispatchers.IO] internally.
     *
     * @return [LocalLoopResult] describing the final outcome.
     */
    suspend fun execute(options: LocalLoopOptions): LocalLoopResult
}

/**
 * Default [LocalLoopExecutor] that delegates [execute] to the canonical local execution path.
 *
 * 人在手机上直接说的、中心经桥接 Agent 交来的整段目标,都由 [LoopController] 做:看一眼、做一步、再看一眼。
 * 经网关来的 `goal_execution` / `task_assign` 走 [com.ufo.galaxy.agent.EdgeExecutor](它要回逐步的截图与
 * 感知上报),问模型下一步的方式是同一个
 * ([com.ufo.galaxy.inference.LocalPlannerService.nextStep])。
 *
 * A readiness snapshot is logged before each execution so that diagnostics capture
 * the subsystem state at the time the request was received.
 *
 * @param loopController     The closed loop.
 * @param readinessProvider  Used to check and log readiness before execution starts.
 * @param onFinished         每做完一次记一笔(做过什么、成没成),交接上下文时给中心看最近几次。
 */
class DefaultLocalLoopExecutor(
    private val loopController: LoopController,
    private val readinessProvider: LocalLoopReadinessProvider,
    private val carryOn: CarryOn? = null,
    private val onFinished: (SessionHistorySummary) -> Unit = {}
) : LocalLoopExecutor {

    private val oneAtATime = Mutex()

    companion object {
        private const val TAG = "GALAXY:LOCAL:EXECUTOR"

        /**
         * Stop-reason used when execution is blocked because one or more critical
         * subsystems are unavailable (accessibility service, screenshot capture, etc.).
         * Corresponds to [LocalLoopState.UNAVAILABLE].
         */
        const val STOP_READINESS_UNAVAILABLE = "readiness_unavailable"

        /**
         * Stop-reason used when execution is blocked because [LocalLoopOptions.sourceRuntimePosture]
         * is [com.ufo.galaxy.runtime.SourceRuntimePosture.CONTROL_ONLY].
         *
         * A `control_only` posture declares that the source device is acting purely as a
         * control/initiator endpoint and must not join local runtime execution. This gate
         * enforces the canonical posture contract from the main-repo PR #533 on the Android
         * execution-entry side.
         *
         * Callers that intend to run a task locally must supply
         * [com.ufo.galaxy.runtime.SourceRuntimePosture.JOIN_RUNTIME] in [LocalLoopOptions].
         */
        const val STOP_POSTURE_CONTROL_ONLY = "posture_control_only"
    }

    override suspend fun execute(options: LocalLoopOptions): LocalLoopResult {
        // ── Posture gate (checked first, before readiness) ─────────────────────
        // A `control_only` posture means the source device must NOT join local runtime
        // execution.  Reject the request immediately so that downstream subsystems
        // (readiness check, goal executor, LoopController) are never invoked.
        if (SourceRuntimePosture.isControlOnly(options.sourceRuntimePosture)) {
            GalaxyLogger.log(
                TAG, mapOf(
                    "event" to "execute_blocked",
                    "reason" to STOP_POSTURE_CONTROL_ONLY,
                    "posture" to options.sourceRuntimePosture
                )
            )
            return LocalLoopResult(
                sessionId = UUID.randomUUID().toString(),
                instruction = options.instruction,
                status = LocalLoopResult.STATUS_FAILED,
                stepCount = 0,
                stopReason = STOP_POSTURE_CONTROL_ONLY,
                error = "Local execution blocked: source_runtime_posture is '${options.sourceRuntimePosture}' " +
                    "(control_only). Supply SourceRuntimePosture.JOIN_RUNTIME to participate in local execution."
            )
        }

        val readiness = readinessProvider.getReadiness()
        GalaxyLogger.log(
            TAG, mapOf(
                "event" to "execute_start",
                "instruction_len" to options.instruction.length,
                "readiness_state" to readiness.state.name,
                "blocker_count" to readiness.blockers.size,
                "blockers" to readiness.blockers.joinToString { it.name }
            )
        )

        // Gate: block execution when one or more critical subsystems are unavailable.
        if (readiness.state == LocalLoopState.UNAVAILABLE) {
            val blockerList = readiness.blockers.joinToString { it.name }
            GalaxyLogger.log(
                TAG, mapOf(
                    "event" to "execute_blocked",
                    "reason" to STOP_READINESS_UNAVAILABLE,
                    "blockers" to blockerList
                )
            )
            // 枚举名给程序看,说人话的原因给人看 —— 「无障碍授权被强行停止吊销了,
            // 回设置里重新勾选」这句话,一个 ACCESSIBILITY_SERVICE_DISABLED 说不出来。
            val human = readinessProvider.humanBlockers()
            return LocalLoopResult(
                sessionId = UUID.randomUUID().toString(),
                instruction = options.instruction,
                status = LocalLoopResult.STATUS_FAILED,
                stepCount = 0,
                stopReason = STOP_READINESS_UNAVAILABLE,
                error = buildString {
                    append("本地闭环不可用，阻塞项：").append(blockerList)
                    if (human.isNotEmpty()) {
                        append("\n").append(human.joinToString("\n") { "· $it" })
                    }
                }
            )
        }

        // 手机只有一块屏幕:人直接说的和中心交来的整段目标排队做,不同时在屏幕上动手。
        val kept = carryOn?.begin(options)
        val (loopResult, startedAt) = try {
            oneAtATime.withLock {
                val startedAt = System.currentTimeMillis()
                keepingSteps(kept) {
                    loopController.execute(options.instruction, options.constraints + CarryOn.note(options), options.maxSteps)
                } to startedAt
            }
        } finally {
            kept?.let { carryOn?.end(it.id) }
        }
        val endedAt = System.currentTimeMillis()
        onFinished(
            SessionHistorySummary(
                sessionId = loopResult.sessionId,
                originalGoal = loopResult.instruction,
                startTimeMs = startedAt,
                endTimeMs = endedAt,
                durationMs = endedAt - startedAt,
                stepCount = loopResult.steps.size,
                status = loopResult.status,
                stopReason = loopResult.stopReason,
                error = loopResult.error,
                planCount = loopResult.steps.size,
                actionCount = loopResult.steps.size
            )
        )

        GalaxyLogger.log(
            TAG, mapOf(
                "event" to "execute_done",
                "session_id" to loopResult.sessionId,
                "status" to loopResult.status,
                "steps" to loopResult.steps.size,
                "stop_reason" to (loopResult.stopReason ?: "")
            )
        )

        return LocalLoopResult(
            sessionId = loopResult.sessionId,
            instruction = loopResult.instruction,
            status = loopResult.status,
            stepCount = loopResult.steps.size,
            stopReason = loopResult.stopReason,
            error = loopResult.error,
            answer = loopResult.answer,
            source_runtime_posture = options.sourceRuntimePosture
        )
    }

    /** 边做边记走到哪一步了。 */
    private suspend fun keepingSteps(kept: CarryOn.Item?, run: suspend () -> LoopResult): LoopResult = coroutineScope {
        val watch = kept?.let {
            // Unconfined:状态一变当场就记,不等下一次调度 —— 步子快的时候不漏
            launch(Dispatchers.Unconfined) {
                var last = 0
                loopController.status.collect { s ->
                    if (s is LoopStatus.Running && s.stepIndex > last) {
                        last = s.stepIndex
                        carryOn?.step(it.id, s.currentAction)
                    }
                }
            }
        }
        try {
            run()
        } finally {
            watch?.cancel()
        }
    }
}
