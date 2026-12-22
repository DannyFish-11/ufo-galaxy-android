package com.ufo.galaxy.loop

import android.os.SystemClock
import com.ufo.galaxy.agent.EdgeExecutor
import com.ufo.galaxy.agent.ImageScaler
import com.ufo.galaxy.agent.NoOpImageScaler
import com.ufo.galaxy.agent.scaleForPlanning
import com.ufo.galaxy.inference.LlamaServerController
import com.ufo.galaxy.local.FailureCode
import com.ufo.galaxy.local.PostActionObserver
import com.ufo.galaxy.local.StagnationDetector
import com.ufo.galaxy.local.StepObservation
import com.ufo.galaxy.observability.GalaxyLogger
import com.ufo.galaxy.perception.UiStructuredSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

/**
 * Orchestrates the full local closed-loop automation pipeline:
 *
 *   natural-language instruction
 *     → screenshot capture
 *     → [LocalPlanner] inference (unified VLM) via [PlannerFallbackLadder]
 *     → stagnation / plan-repeat guard
 *     → [ExecutorBridge] action dispatch (unified-VLM grounding via [GroundingFallbackLadder]
 *         + AccessibilityService)
 *     → post-action screenshot + [PostActionObserver] observation
 *     → [StagnationDetector] step guard
 *     → repeat until completion or budget / timeout / stagnation termination
 *
 * Progress is exposed via [status] ([StateFlow]) so the UI layer can observe
 * each state transition without polling. All blocking work runs on [Dispatchers.IO];
 * callers must invoke [execute] from a coroutine — never from the main thread.
 *
 * Each step is logged with: step index, action type, intent, execution result,
 * confidence score, grounding stage, UI-change flag, and stop reason (on termination).
 *
 * @param localPlanner           Plans [ActionSequence]s from instruction + screenshot.
 * @param executorBridge         Dispatches each [ActionStep] to the device.
 * @param screenshotProvider     Captures JPEG screenshots of the device screen.
 * @param maxSteps               Hard cap on total dispatched steps (including replans).
 * @param maxRetriesPerStep      Max retries for a single failing step before giving up.
 * @param stagnationDetector     Detects repeated-action and no-UI-change stalls.
 * @param postActionObserver     Records structured post-action observations.
 * @param stepTimeoutMs          Per-step wall-clock timeout in milliseconds; 0 = disabled.
 * @param goalTimeoutMs          Total session wall-clock timeout in milliseconds; 0 = disabled.
 */
class LoopController(
    private val localPlanner: LocalPlanner,
    private val executorBridge: ExecutorBridge,
    private val screenshotProvider: EdgeExecutor.ScreenshotProvider,
    val maxSteps: Int = DEFAULT_MAX_STEPS,
    val maxRetriesPerStep: Int = DEFAULT_MAX_RETRIES,
    private val stagnationDetector: StagnationDetector = StagnationDetector(),
    private val postActionObserver: PostActionObserver = PostActionObserver(),
    val stepTimeoutMs: Long = DEFAULT_STEP_TIMEOUT_MS,
    val goalTimeoutMs: Long = DEFAULT_GOAL_TIMEOUT_MS,
    /**
     * 规划步送图前的缩放器。默认 [NoOpImageScaler](JVM 单测用),生产由
     * `UFOGalaxyApplication` 传入 `AndroidBitmapScaler`。
     */
    private val imageScaler: ImageScaler = NoOpImageScaler(),
    /**
     * 规划服务端的上下文窗口(`llama-server -c`)。与 [EdgeExecutor] 用同一个常量 ——
     * 拉起服务的数与算预算的数必须是同一个。
     */
    private val plannerContextSize: Int = LlamaServerController.DEFAULT_CONTEXT_SIZE,
    /** 规划一次的生成预算(token)。 */
    private val plannerGenerationReserve: Int = EdgeExecutor.DEFAULT_PLANNER_GENERATION_RESERVE,
    /**
     * 结构化感知通道(无障碍树快照)。
     *
     * 它在这里的作用不是"锦上添花",而是**让这条循环在没有截图时仍然能跑**:
     *
     *  · 设备 API < 30 —— `takeScreenshot` 是 API 30 才引入的,而本模块 minSdk 26;
     *  · 当前是 `FLAG_SECURE` 窗口(银行、密码页)—— 截图必然失败;
     *  · 撞上平台的 333ms 节流。
     *
     * 这三种情况下此前整条会话直接以 `screenshot_failed` 终止 —— 哪怕树完全读得到、
     * 定位与执行都不需要那张图。生产接线里这一路一直是接着的
     * ([com.ufo.galaxy.UFOGalaxyApplication] 把同一个 provider 注入了 ExecutorBridge),
     * 只是循环自己没用上。
     *
     * null(默认,仅单测用)= 无结构化通道,截图失败即终止,与旧行为一致。
     */
    private val uiSnapshotProvider: com.ufo.galaxy.perception.UiSnapshotProvider? = null,
    /** 闭环里每做完一步等界面落定的轮询间隔(毫秒);0 = 不等(单测用)。 */
    private val settlePollMs: Long = DEFAULT_SETTLE_POLL_MS
) {

    companion object {
        const val DEFAULT_MAX_STEPS = 10
        const val DEFAULT_MAX_RETRIES = 2
        const val DEFAULT_STEP_TIMEOUT_MS = 0L   // disabled by default
        const val DEFAULT_GOAL_TIMEOUT_MS = 0L   // disabled by default

        internal const val TAG = "GALAXY:LOOP"

        const val STATUS_SUCCESS = "success"
        const val STATUS_FAILED = "failed"
        const val STATUS_CANCELLED = "cancelled"

        /**
         * 模型明确发了终止动作（[ACTION_FINISH]），也就是它自己声明"目标达成了"。
         * 这是唯一一种**有依据**的完成。
         */
        const val STOP_TASK_COMPLETE = "task_complete"

        /**
         * 计划步走完了，但模型从没说过"办完了"。
         *
         * ## 为什么要把它和 [STOP_TASK_COMPLETE] 分开
         * 此前两者是同一个:只要 `stepIndex` 走到计划末尾就报 `task_complete`。可是
         * "计划步走完了"与"目标达成了"是两件事 —— 规划器完全可能给出一份不足以完成
         * 任务的计划,每一步都执行成功,然后循环报"完成"。这是"每步都成功、什么也没
         * 做成"这一族问题在**最外层**的那一个。
         *
         * 现在两者在日志与 [LoopResult.stopReason] 里分得开，但**判定不变**：两者都仍是
         * [STATUS_SUCCESS]。这是刻意的 —— 规则兜底规划器从不发终止动作，模型也不一定
         * 每次都发，此刻把它收紧成失败，会让一批任务立刻由成功变失败，而现在还没有
         * 任何真机数据能说明那个比例有多大。先让它可见，等有了数据再决定要不要收紧。
         */
        const val STOP_PLAN_EXHAUSTED = "plan_exhausted"

        /**
         * 终止动作:模型用它声明"目标已达成,不用再操作了"。
         *
         * 不落地成任何设备动作 —— 不定位、不派发,由 [ExecutorBridge] 直接判成功。
         * 各家成熟的手机 GUI agent 框架都有这么一个动作(叫 FINISH / DONE /
         * status:complete 不等),作用正是把"我认为办完了"从"我的步骤列表到头了"里
         * 区分出来。
         */
        const val ACTION_FINISH = "finish"

        /** 模型看过屏幕后说这件事做不了;不落地成动作,原因就是会话的失败原因。 */
        const val ACTION_GIVE_UP = "give_up"
        const val STOP_GAVE_UP = "gave_up"

        const val DEFAULT_SETTLE_POLL_MS = 150L
        /** 动作发出后先等这么多个轮询间隔再看:起应用、转场有一小段还是旧界面。 */
        private const val SETTLE_LEAD_POLLS = 2
        private const val SETTLE_MAX_POLLS = 10
        /** 给模型看的「已经做过的」最多带几条。 */
        private const val MAX_HISTORY_LINES = 12
        /** 模型从元素清单里选定的那个元素的编号(见 [com.ufo.galaxy.inference.LocalPlannerService.nextStep])。 */
        private const val PARAM_ELEMENT = "element"
        const val STOP_MAX_STEPS = "max_steps_reached"
        const val STOP_MODEL_UNAVAILABLE = "model_unavailable"
        /**
         * 截图拿不到,**而且**树也读不到 —— 两条感知通道都没有,这一步无从判断。
         *
         * 只有截图失败**不再**是终止条件:见 [uiSnapshotProvider]。
         */
        const val STOP_SCREENSHOT_FAILED = "screenshot_failed"
        const val STOP_PLAN_FAILED = "plan_failed"
        const val STOP_REPLAN_FAILED = "replan_failed"
        const val STOP_STEP_EXHAUSTED = "step_retries_exhausted"
        const val STOP_CANCELLED_BY_REMOTE = "cancelled_by_remote_task"
        const val STOP_BLOCKED_BY_REMOTE = "blocked_by_remote_task"
        const val STOP_BY_USER = "stopped_by_user"
        const val STOP_STAGNATION = "stagnation_detected"
        const val STOP_STEP_TIMEOUT = "step_timeout"
        const val STOP_GOAL_TIMEOUT = "goal_timeout"
    }

    /**
     * CRITICAL-13: Atomic state for remote task cancellation.
     * Combines [cancelRequested] and [isRemoteTaskActive] into a single AtomicReference
     * to ensure the two flags are updated atomically and always observed consistently.
     */
    private data class RemoteTaskState(val cancelRequested: Boolean, val isRemoteTaskActive: Boolean)

    private val remoteTaskState = AtomicReference(RemoteTaskState(false, false))

    /**
     * When `true`, a remote (Gateway-assigned) task is executing and local [execute]
     * calls will return immediately with [STATUS_CANCELLED] / [STOP_BLOCKED_BY_REMOTE]
     * rather than starting a new local session.
     *
     * Set by [cancelForRemoteTask]; cleared by [clearRemoteTaskBlock].
     */
    val isRemoteTaskActive: Boolean
        get() = remoteTaskState.get().isRemoteTaskActive

    /**
     * Cancels any currently-running [execute] session and blocks new local sessions
     * until [clearRemoteTaskBlock] is called.
     *
     * Called by [com.ufo.galaxy.runtime.RuntimeController.onRemoteTaskStarted] when the
     * Gateway assigns a `task_assign` or `goal_execution` to this device.
     */
    fun cancelForRemoteTask() {
        remoteTaskState.set(RemoteTaskState(cancelRequested = true, isRemoteTaskActive = true))
    }

    /**
     * Clears the remote-task block set by [cancelForRemoteTask].
     *
     * Called by [com.ufo.galaxy.runtime.RuntimeController.onRemoteTaskFinished] after the
     * device has sent back `task_result` / `goal_result` to the Gateway. After this call,
     * local [execute] sessions may start normally again.
     */
    fun clearRemoteTaskBlock() {
        remoteTaskState.set(RemoteTaskState(cancelRequested = false, isRemoteTaskActive = false))
    }

    /** Resets only the cancel flag (used at the start of a new local session). */
    private fun clearCancelRequested() {
        // 真 bug 修复(竞态):此前是非原子的 get() + set(copy) —— 若在两步之间
        // cancelForRemoteTask() 把状态置为 {cancel=true, remoteActive=true},本方法会用
        // 过期快照整体覆盖,同时丢掉取消请求与远程占用标记,导致本地会话既取消不掉
        // 又绕过远程互斥门。改用 updateAndGet 做 CAS 更新,只翻转 cancelRequested。
        remoteTaskState.updateAndGet { it.copy(cancelRequested = false) }
    }

    @Volatile private var userStopRequested = false

    /**
     * 人按了停止:手头这一步做完就停,后面的不做。不挡下一件事 —— 新的 [execute] 一开始就清掉它。
     * 没有在做的事时按了没有效果。
     */
    fun stopByUser() {
        if (_status.value is LoopStatus.Running) userStopRequested = true
    }

    private val _status = MutableStateFlow<LoopStatus>(LoopStatus.Idle)

    /**
     * Current loop session status. Updated on every state transition.
     * Observe from the UI layer to drive progress indicators.
     */
    val status: StateFlow<LoopStatus> = _status.asStateFlow()

    /**
     * Executes the automation pipeline for [instruction].
     *
     * Must be called from a coroutine (not the main thread). Internally suspends on
     * [Dispatchers.IO]; the calling coroutine's dispatcher is not disturbed on return.
     *
     * 规划后端会逐步决定时([LocalPlanner.nextStep])走闭环:看一眼屏幕、做一步、再看一眼,直到模型看见目标
     * 达成。没有模型时退回一次排完的计划(关键字规则),那时候没有东西能看懂屏幕。两种走的是同一个循环:
     * 同一套取消、超时、步数、停滞与逐步观察。
     *
     * @param instruction Natural-language task to automate.
     * @param constraints 做这件事时的要求(中心委派时带过来的)。
     * @param stepLimit   这一次最多做几步;null 用 [maxSteps]。
     * @return [LoopResult] describing the final outcome.
     */
    suspend fun execute(
        instruction: String,
        constraints: List<String> = emptyList(),
        stepLimit: Int? = null
    ): LoopResult = withContext(Dispatchers.IO) {
        val maxSteps = stepLimit?.coerceAtLeast(1) ?: this@LoopController.maxSteps
        val sessionId = UUID.randomUUID().toString()
        val goalStartMs = SystemClock.elapsedRealtime()

        // Block new local sessions while a remote (Gateway) task is active.
        if (remoteTaskState.get().isRemoteTaskActive) {
            GalaxyLogger.log(TAG, mapOf(
                "event" to "session_blocked",
                "session_id" to sessionId,
                "reason" to STOP_BLOCKED_BY_REMOTE
            ))
            _status.value = LoopStatus.Idle
            return@withContext LoopResult(
                sessionId = sessionId,
                instruction = instruction,
                status = STATUS_CANCELLED,
                steps = emptyList(),
                stopReason = STOP_BLOCKED_BY_REMOTE,
                error = "Local execution blocked while remote task is active",
                failureCode = FailureCode.LOOP_BLOCKED_BY_REMOTE
            )
        }

        // Reset cancel flag and stagnation state at the start of each new session.
        clearCancelRequested()
        userStopRequested = false
        stagnationDetector.reset()

        GalaxyLogger.log(
            TAG, mapOf(
                "event" to "session_start",
                "session_id" to sessionId,
                "instruction" to instruction.take(120),
                "max_steps" to maxSteps,
                "max_retries_per_step" to maxRetriesPerStep,
                "step_timeout_ms" to stepTimeoutMs,
                "goal_timeout_ms" to goalTimeoutMs
            )
        )

        _status.value = LoopStatus.Running(sessionId, 0, 0, "Initializing")

        // ── Phase 1: initial screenshot ───────────────────────────────────────
        // 截图拿不到时不再直接终止:只要树读得到,定位与变化检测都还有依据。
        val initialCapture = captureScreenshot(sessionId)
        val initialSnapshot = captureSnapshot()
        var lastTreeSignature = signatureOf(initialSnapshot)
        if (initialCapture == null && lastTreeSignature == null) {
            return@withContext terminateFailed(
                sessionId, instruction,
                stopReason = STOP_SCREENSHOT_FAILED,
                error = withScreenshotReason("首次截图失败，且无障碍树也读不到（两条感知通道都没有）"),
                stepIndex = 0,
                failureCode = FailureCode.SCREENSHOT_CAPTURE_FAILED
            )
        }
        if (initialCapture == null) {
            GalaxyLogger.log(TAG, mapOf(
                "event" to "screenshot_unavailable_tree_only",
                "session_id" to sessionId,
                "reason" to (lastScreenshotError ?: "unknown")
            ))
        }
        val initialJpeg = initialCapture?.first ?: ByteArray(0)
        val initW = initialCapture?.second ?: 0
        val initH = initialCapture?.third ?: 0

        // ── Phase 2: 第一步(闭环),没有模型才一次排完 ─────────────────────────
        val history = mutableListOf<String>()
        val firstStep = decideNext(
            sessionId, instruction, constraints, history, Frame(initialCapture, initialSnapshot), stepNumber = 1
        )
        /** 这一次会话里每一步都看着真实的屏幕定。 */
        val closedLoop = firstStep != null
        // 真 bug 修复(规划输入没有预算):此前这里把**全分辨率**截图的 base64 直接送进
        // 规划器,而服务端 `-c` 恒 4096。实测(见 VisionContextBudgetTest):1080×2400 原图
        // = 3230 个视觉 token,预算 3456 —— 只剩 226 个 token 给指令;1440×3200 = 5814,
        // 直接装不下。而全链路没有任何一处数过这个数,溢出表现为"模型忽然不听话"
        // (prompt 被静默截断)而不是一个明确的失败。
        val sequence = if (firstStep != null) {
            ActionSequence(sessionId, instruction, listOf(firstStep))
        } else {
            val initialBase64 = if (initialJpeg.isEmpty()) null
                else budgetedPlanningImage(sessionId, initialJpeg, initW, initH, instruction)
            localPlanner.plan(sessionId, instruction, initialBase64)
        }
        if (sequence.steps.isEmpty()) {
            return@withContext terminateFailed(
                sessionId, instruction,
                stopReason = STOP_PLAN_FAILED,
                error = "Planning produced no steps",
                stepIndex = 0,
                failureCode = FailureCode.PLAN_ALL_STAGES_EXHAUSTED
            )
        }

        // Record plan signature for repeated-plan detection.
        val initialPlanSig = stagnationDetector.buildPlanSignature(
            sequence.steps.map { it.actionType to it.intent }
        )
        stagnationDetector.recordPlan(initialPlanSig)

        // ── Phase 3: execution loop ───────────────────────────────────────────
        val executedSteps = mutableListOf<ActionStep>()
        val observations = mutableListOf<StepObservation>()
        var planSteps = sequence.steps
        var stepIndex = 0
        var stepsConsumed = 0
        var prevJpeg: ByteArray? = initialJpeg
        /** 模型是否发过终止动作。决定收尾时记 task_complete 还是 plan_exhausted。 */
        var finishDeclared = false
        /** 模型宣布完成时说的结果。 */
        var answer: String? = null
        /** 上一步之后看到的那一帧:下一步就是看着它定的,执行时也用它,不再截一次。 */
        var decidedOn: Frame? = if (closedLoop) Frame(initialCapture, initialSnapshot) else null
        var failuresInARow = 0

        // 闭环里模型说的「办完了」不占步数:步数正好用完时,它仍然可以是完成
        while (stepIndex < planSteps.size &&
            (stepsConsumed < maxSteps || (closedLoop && planSteps[stepIndex].actionType == ACTION_FINISH))
        ) {
            // ── Goal timeout check ──────────────────────────────────────────────
            if (goalTimeoutMs > 0 && (SystemClock.elapsedRealtime() - goalStartMs) >= goalTimeoutMs) {
                return@withContext terminateFailed(
                    sessionId, instruction, executedSteps,
                    stopReason = STOP_GOAL_TIMEOUT,
                    error = "Goal timeout (${goalTimeoutMs}ms) exceeded at step ${stepsConsumed + 1}",
                    stepIndex = stepsConsumed,
                    failureCode = FailureCode.LOOP_GOAL_TIMEOUT,
                    observations = observations
                )
            }

            // ── Cancellation check: the person holding the phone, or a remote task ──
            val byUser = userStopRequested
            if (byUser || remoteTaskState.get().cancelRequested) {
                val reason = if (byUser) STOP_BY_USER else STOP_CANCELLED_BY_REMOTE
                GalaxyLogger.log(TAG, mapOf(
                    "event" to "session_cancelled",
                    "session_id" to sessionId,
                    "step_index" to stepsConsumed,
                    "reason" to reason
                ))
                _status.value = LoopStatus.Idle
                return@withContext LoopResult(
                    sessionId = sessionId,
                    instruction = instruction,
                    status = STATUS_CANCELLED,
                    steps = executedSteps,
                    stopReason = reason,
                    error = if (byUser) "你在手机上按了停止" else "Cancelled by remote task assignment",
                    failureCode = if (byUser) FailureCode.LOOP_STOPPED_BY_USER else FailureCode.LOOP_CANCELLED_BY_REMOTE,
                    observations = observations
                )
            }

            val step = planSteps[stepIndex]
            val displayIndex = stepsConsumed + 1

            // 闭环里的两个终止动作:都是看过屏幕之后说的,不是一次操作,不进步数、不碰执行器。
            if (closedLoop && step.actionType == ACTION_FINISH) {
                finishDeclared = true
                answer = step.intent.trim().ifEmpty { null }
                stepIndex = planSteps.size
                break
            }
            if (step.actionType == ACTION_GIVE_UP) {
                return@withContext terminateFailed(
                    sessionId, instruction, executedSteps,
                    stopReason = STOP_GAVE_UP,
                    error = step.intent.trim().ifEmpty { "看过屏幕,这件事在手机上做不了" },
                    stepIndex = stepsConsumed,
                    failureCode = FailureCode.LOOP_GAVE_UP,
                    observations = observations
                )
            }

            _status.value = LoopStatus.Running(
                sessionId = sessionId,
                stepIndex = displayIndex,
                totalSteps = planSteps.size,
                currentAction = "${step.actionType}: ${step.intent.take(60)}"
            )

            GalaxyLogger.log(
                TAG, mapOf(
                    "event" to "step_start",
                    "session_id" to sessionId,
                    "step_index" to displayIndex,
                    "step_id" to step.id,
                    "action_type" to step.actionType,
                    "intent" to step.intent.take(120)
                )
            )

            // Capture a fresh screenshot for this step.
            val seen = decidedOn
            decidedOn = null
            val stepCapture = if (seen != null) seen.capture else captureScreenshot(sessionId)
            val stepTreeSignature = if (seen != null) signatureOf(seen.snapshot) else signatureOf(captureSnapshot())
            // 只有**两条感知通道都没有**才算这一步没法做:光是截图失败,树还在,
            // 定位走树救场、变化检测走树指纹,都还成立。
            if (stepCapture == null && stepTreeSignature == null) {
                val obs = StepObservation.failure(
                    stepId = step.id,
                    actionType = step.actionType,
                    intent = step.intent,
                    failureCode = FailureCode.SCREENSHOT_CAPTURE_FAILED,
                    summary = withScreenshotReason("动作前截图失败，且无障碍树也读不到"),
                    screenshotCaptured = false
                )
                observations.add(obs)
                val failedStep = step.copy(
                    status = StepStatus.FAILED,
                    failureReason = withScreenshotReason("动作前截图失败，且无障碍树也读不到"),
                    failureCode = FailureCode.SCREENSHOT_CAPTURE_FAILED
                )
                executedSteps.add(failedStep)
                return@withContext terminateFailed(
                    sessionId, instruction, executedSteps,
                    stopReason = STOP_SCREENSHOT_FAILED,
                    error = withScreenshotReason("第 $displayIndex 步：截图与无障碍树都读不到"),
                    stepIndex = displayIndex,
                    failureCode = FailureCode.SCREENSHOT_CAPTURE_FAILED,
                    observations = observations
                )
            }

            val stepJpeg = stepCapture?.first ?: ByteArray(0)
            val screenW = stepCapture?.second ?: 0
            val screenH = stepCapture?.third ?: 0
            val stepStartMs = SystemClock.elapsedRealtime()

            // Execute via ExecutorBridge (grounding fallback ladder + AccessibilityService dispatch).
            val resultStep = executorBridge.execute(step, stepJpeg, screenW, screenH)

            // ── Step timeout check ──────────────────────────────────────────────
            val stepElapsedMs = SystemClock.elapsedRealtime() - stepStartMs
            if (stepTimeoutMs > 0 && stepElapsedMs >= stepTimeoutMs) {
                val obs = StepObservation.failure(
                    stepId = step.id,
                    actionType = step.actionType,
                    intent = step.intent,
                    failureCode = FailureCode.LOOP_STEP_TIMEOUT,
                    summary = "Step exceeded timeout (${stepTimeoutMs}ms)"
                )
                observations.add(obs)
                executedSteps.add(resultStep.copy(
                    status = StepStatus.FAILED,
                    failureReason = "Step timeout (${stepTimeoutMs}ms)",
                    failureCode = FailureCode.LOOP_STEP_TIMEOUT
                ))
                return@withContext terminateFailed(
                    sessionId, instruction, executedSteps,
                    stopReason = STOP_STEP_TIMEOUT,
                    error = "Step $displayIndex exceeded timeout (${stepTimeoutMs}ms)",
                    stepIndex = displayIndex,
                    failureCode = FailureCode.LOOP_STEP_TIMEOUT,
                    observations = observations
                )
            }

            // Capture post-action screenshot for UI-change detection.
            if (closedLoop) settle()
            val postCapture = captureScreenshot(sessionId)
            val postJpeg = postCapture?.first
            val postSnapshot = captureSnapshot()
            // 动作后的树指纹。它是比像素更准的变化判据(像素会被动画、闪烁的光标、
            // 跳动的时间戳搅动),也是没有截图时唯一可用的判据。
            val postTreeSignature = signatureOf(postSnapshot)

            // Build structured post-action observation.
            val observation = postActionObserver.observe(
                stepId = step.id,
                actionType = step.actionType,
                intent = step.intent,
                actionSucceeded = resultStep.status == StepStatus.SUCCESS,
                failureCode = resultStep.failureCode,
                confidence = resultStep.confidence,
                targetMatched = if (resultStep.confidence > 0f) true else null,
                beforeJpeg = prevJpeg,
                afterJpeg = postJpeg,
                beforeTreeSignature = stepTreeSignature ?: lastTreeSignature,
                afterTreeSignature = postTreeSignature
            )
            observations.add(observation)

            // Update prevJpeg for the next iteration's UI-change comparison.
            if (postJpeg != null) prevJpeg = postJpeg
            if (postTreeSignature != null) lastTreeSignature = postTreeSignature

            executedSteps.add(resultStep)
            stepsConsumed++

            GalaxyLogger.log(
                TAG, mapOf(
                    "event" to "step_result",
                    "session_id" to sessionId,
                    "step_index" to displayIndex,
                    "step_id" to resultStep.id,
                    "action_type" to resultStep.actionType,
                    "success" to (resultStep.status == StepStatus.SUCCESS),
                    "confidence" to resultStep.confidence,
                    "failure_reason" to (resultStep.failureReason ?: ""),
                    "failure_code" to (resultStep.failureCode?.token ?: ""),
                    "ui_changed" to observation.uiChanged
                )
            )

            // ── 闭环:做成没做成,都看着做完之后的屏幕定下一步 ─────────────────
            if (closedLoop) {
                failuresInARow = if (resultStep.status == StepStatus.SUCCESS) 0 else failuresInARow + 1
                val stuck = stagnationDetector.recordStep(observation)
                if (stuck != null || failuresInARow > maxRetriesPerStep) {
                    return@withContext terminateFailed(
                        sessionId, instruction, executedSteps,
                        stopReason = if (stuck != null) STOP_STAGNATION else STOP_STEP_EXHAUSTED,
                        error = if (stuck != null) "第 $displayIndex 步后没有进展:${stuck.description}"
                            else "连着 $failuresInARow 步没做成:${resultStep.failureReason}",
                        stepIndex = displayIndex,
                        failureCode = stuck ?: FailureCode.LOOP_STEP_RETRIES_EXHAUSTED,
                        observations = observations
                    )
                }
                history += historyLine(displayIndex, resultStep, observation.uiChanged)
                val frame = Frame(postCapture, postSnapshot)
                val next = decideNext(sessionId, instruction, constraints, history, frame, displayIndex + 1)
                    ?: return@withContext terminateFailed(
                        sessionId, instruction, executedSteps,
                        stopReason = STOP_PLAN_FAILED,
                        error = "第 $displayIndex 步之后,本地模型没答上来下一步做什么",
                        stepIndex = displayIndex,
                        failureCode = FailureCode.PLAN_ALL_STAGES_EXHAUSTED,
                        observations = observations
                    )
                planSteps = listOf(next)
                stepIndex = 0
                decidedOn = frame
                continue
            }

            if (resultStep.status == StepStatus.SUCCESS) {
                // 终止动作:模型说"办完了"。立刻收尾,不做停滞检查 ——
                // finish 天然不改变界面,再送进停滞检测会被算成"又一步没有进展",
                // 有概率把一次**有依据的完成**判成 stagnation 失败。
                if (step.actionType == ACTION_FINISH) {
                    finishDeclared = true
                    stepIndex = planSteps.size
                    break
                }

                // ── Stagnation check after successful step ──────────────────────
                val stagnationCode = stagnationDetector.recordStep(observation)
                if (stagnationCode != null) {
                    return@withContext terminateFailed(
                        sessionId, instruction, executedSteps,
                        stopReason = STOP_STAGNATION,
                        error = "Stagnation detected after step $displayIndex: ${stagnationCode.description}",
                        stepIndex = displayIndex,
                        failureCode = stagnationCode,
                        observations = observations
                    )
                }
                stepIndex++
                continue
            }

            // ── Step failed: record stagnation signal before replanning ─────────
            val stagnationCode = stagnationDetector.recordStep(observation)
            if (stagnationCode != null) {
                return@withContext terminateFailed(
                    sessionId, instruction, executedSteps,
                    stopReason = STOP_STAGNATION,
                    error = "Stagnation detected at step $displayIndex: ${stagnationCode.description}",
                    stepIndex = displayIndex,
                    failureCode = stagnationCode,
                    observations = observations
                )
            }

            // ── Step failed: attempt replan if retries allow ─────────────────────
            val retries = resultStep.retries
            if (retries < maxRetriesPerStep && stepsConsumed < maxSteps) {
                val replanCapture = captureScreenshot(sessionId)
                // 重规划与首次规划走同一套预算 —— 此前这里同样送全分辨率原图。
                val replanBase64 = replanCapture?.let { (jpeg, w, h) ->
                    if (jpeg.isEmpty()) null else budgetedPlanningImage(sessionId, jpeg, w, h, instruction)
                }

                val replanSequence = localPlanner.replan(
                    sessionId = sessionId,
                    instruction = instruction,
                    failedStep = resultStep,
                    failureReason = resultStep.failureReason ?: "unknown failure",
                    screenshotBase64 = replanBase64
                )

                if (replanSequence.steps.isEmpty()) {
                    return@withContext terminateFailed(
                        sessionId, instruction, executedSteps,
                        stopReason = STOP_REPLAN_FAILED,
                        error = "Replan produced no steps at step $displayIndex",
                        stepIndex = displayIndex,
                        failureCode = FailureCode.PLAN_REPLAN_EXHAUSTED,
                        observations = observations
                    )
                }

                // Check repeated-plan stagnation.
                val replanSig = stagnationDetector.buildPlanSignature(
                    replanSequence.steps.map { it.actionType to it.intent }
                )
                val planStagnation = stagnationDetector.recordPlan(replanSig)
                if (planStagnation != null) {
                    return@withContext terminateFailed(
                        sessionId, instruction, executedSteps,
                        stopReason = STOP_STAGNATION,
                        error = "Repeated-plan stagnation at step $displayIndex",
                        stepIndex = displayIndex,
                        failureCode = planStagnation,
                        observations = observations
                    )
                }

                // Retry: put the replanned steps at the front of the remaining plan,
                // incrementing the retry counter for the first (current) step.
                val retryStep = replanSequence.steps[0].copy(
                    retries = retries + 1,
                    id = resultStep.id
                )
                planSteps = listOf(retryStep) +
                    replanSequence.steps.drop(1) +
                    planSteps.drop(stepIndex + 1)
                stepIndex = 0
                continue
            }

            // No retries left — session fails.
            return@withContext terminateFailed(
                sessionId, instruction, executedSteps,
                stopReason = STOP_STEP_EXHAUSTED,
                error = "Step $displayIndex failed after $retries retries: ${resultStep.failureReason}",
                stepIndex = displayIndex,
                failureCode = FailureCode.LOOP_STEP_RETRIES_EXHAUSTED,
                observations = observations
            )
        }

        // ── Loop exited normally (all steps done or budget exhausted) ─────────
        val budgetExhausted = stepsConsumed >= maxSteps && stepIndex < planSteps.size
        // task_complete 与 plan_exhausted 的区别:前者是模型明确说"办完了"(有依据),
        // 后者只是步骤列表到头了(无依据)。判定仍然一致 —— 见 STOP_PLAN_EXHAUSTED 的
        // 文档:此刻收紧会让一批任务立刻由成功变失败,而还没有真机数据能说明比例。
        val stopReason = when {
            budgetExhausted -> STOP_MAX_STEPS
            finishDeclared -> STOP_TASK_COMPLETE
            else -> STOP_PLAN_EXHAUSTED
        }
        val finalStatus = if (budgetExhausted) STATUS_FAILED else STATUS_SUCCESS
        val terminalFailureCode = if (budgetExhausted) FailureCode.LOOP_MAX_STEPS_REACHED else null

        GalaxyLogger.log(
            TAG, mapOf(
                "event" to "session_end",
                "session_id" to sessionId,
                "stop_reason" to stopReason,
                "steps_executed" to stepsConsumed,
                "final_status" to finalStatus,
                // 单独一个字段,便于回流后直接统计"多少比例的任务模型真的说了办完了"。
                // 要不要把 plan_exhausted 收紧成失败,取决于这个数。
                "goal_declared_complete" to finishDeclared
            )
        )

        val result = LoopResult(
            sessionId = sessionId,
            instruction = instruction,
            status = finalStatus,
            steps = executedSteps,
            stopReason = stopReason,
            error = if (budgetExhausted) "Maximum step budget ($maxSteps) reached" else null,
            failureCode = terminalFailureCode,
            observations = observations,
            answer = answer
        )

        _status.value = if (finalStatus == STATUS_SUCCESS) {
            LoopStatus.Done(
                sessionId, stepsConsumed,
                if (finishDeclared) "任务完成（模型声明目标已达成），共 $stepsConsumed 步"
                else "计划步已执行完，共 $stepsConsumed 步（模型未声明目标达成）"
            )
        } else {
            LoopStatus.Failed(sessionId, "Max steps reached", stepsConsumed)
        }

        result
    }

    // ── Private helpers ───────────────────────────────────────────────────────

    /**
     * Captures a screenshot and returns ([jpegBytes], [screenWidth], [screenHeight]),
     * or null if the capture fails. Failure is logged but does not throw.
     */
    /**
     * 规划步送图:长边按本次调用的实际预算反推(见 [scaleForPlanning])。
     *
     * 预算不足以支撑最小可读尺寸时返回 null —— 不送图,让规划器只凭指令工作。
     * 送一张糊到读不出图标的图,和送一张会把指令挤掉的图,都是错的。
     */
    private fun budgetedPlanningImage(
        sessionId: String,
        jpegBytes: ByteArray,
        fullWidth: Int,
        fullHeight: Int,
        vararg promptParts: String
    ): String? {
        val planned = imageScaler.scaleForPlanning(
            jpegBytes = jpegBytes,
            fullWidth = fullWidth,
            fullHeight = fullHeight,
            contextSize = plannerContextSize,
            generationReserve = plannerGenerationReserve,
            *promptParts
        )
        GalaxyLogger.log(
            TAG, mapOf(
                "event" to if (planned.hasImage) "planning_image_budgeted" else "planning_image_dropped",
                "session_id" to sessionId,
                "context_size" to plannerContextSize,
                "generation_reserve" to plannerGenerationReserve,
                "vision_token_budget" to planned.visionTokenBudget,
                "max_edge" to planned.maxEdge,
                "scaled_width" to planned.scaledWidth,
                "scaled_height" to planned.scaledHeight,
                "vision_tokens" to planned.visionTokens
            )
        )
        return planned.base64
    }

    /**
     * 最近一次截图失败的原因。截图成功后清空。
     *
     * 此前这里只是 `return null` —— provider 抛出的异常信息(节流 / FLAG_SECURE 窗口 /
     * 能力位被吊销,处置完全不同)在这一层被丢干净,任务最终只报一句
     * `Screenshot capture failed`。真机日志回流回来时无从判断该修什么。
     *
     * 放在实例字段上而不是逐层传参:本类本来就是**单会话**的 —— [_status] 是一条
     * StateFlow,两个并发会话早就会把状态搅乱,并发从来不在契约里。`@Volatile` 只是
     * 保证跨线程可见(execute 在 IO 线程,状态可能被别的线程读)。
     */
    @Volatile
    private var lastScreenshotError: String? = null

    private fun captureScreenshot(sessionId: String): Triple<ByteArray, Int, Int>? {
        return try {
            val jpeg = screenshotProvider.captureJpeg()
            lastScreenshotError = null
            Triple(jpeg, screenshotProvider.screenWidth(), screenshotProvider.screenHeight())
        } catch (e: Exception) {
            lastScreenshotError = e.message ?: e::class.java.simpleName
            GalaxyLogger.log(
                TAG, mapOf(
                    "event" to "screenshot_error",
                    "session_id" to sessionId,
                    "error" to (lastScreenshotError ?: "unknown")
                )
            )
            null
        }
    }

    /**
     * 读一帧无障碍树指纹;没有结构化通道、或这一帧读不到时返回 null。
     *
     * 指纹用于两处:判断动作之后界面变了没有(比像素更准,且截图拿不到时是唯一判据),
     * 以及判断"两条感知通道是不是都没有"。
     */
    private fun captureSnapshot(): UiStructuredSnapshot? =
        try {
            uiSnapshotProvider?.capture()
        } catch (e: Exception) {
            // 感知辅助层绝不该把主链路打挂:窗口切换竞态下节点可能已失效。
            GalaxyLogger.log(TAG, mapOf(
                "event" to "tree_snapshot_error",
                "error" to (e.message ?: "unknown")
            ))
            null
        }

    private fun signatureOf(snapshot: UiStructuredSnapshot?): String? = snapshot?.signature()

    /** 一次看到的屏幕:截图(可能拿不到)和同一刻的元素清单(可能读不到)。 */
    private class Frame(val capture: Triple<ByteArray, Int, Int>?, val snapshot: UiStructuredSnapshot?)

    /** 看着 [frame] 问模型下一步;模型选了清单里的元素就把落点一起带上。null = 不会逐步决定或没答上来。 */
    private fun decideNext(
        sessionId: String,
        instruction: String,
        constraints: List<String>,
        history: List<String>,
        frame: Frame,
        stepNumber: Int
    ): ActionStep? {
        if (!localPlanner.isAvailable()) return null
        val done = history.takeLast(MAX_HISTORY_LINES)
        val elements = frame.snapshot?.toPromptBlock().orEmpty()
        val image = frame.capture?.let { (jpeg, w, h) ->
            if (jpeg.isEmpty()) null
            else budgetedPlanningImage(sessionId, jpeg, w, h, instruction, elements, done.joinToString("\n"))
        }
        val step = localPlanner.nextStep(sessionId, instruction, constraints, done, image, elements, stepNumber)
            ?: return null
        val chosen = step.parameters[PARAM_ELEMENT]?.toIntOrNull()
            ?.let { i -> frame.snapshot?.elements?.firstOrNull { it.index == i } }
        return if (chosen != null && (step.actionType == "tap" || step.actionType == "scroll")) {
            step.copy(target = chosen.centerX to chosen.centerY)
        } else step
    }

    private fun historyLine(number: Int, step: ActionStep, uiChanged: Boolean?): String = buildString {
        append(number).append(". ").append(step.actionType)
        if (step.intent.isNotBlank()) append(" \"").append(step.intent.take(80)).append('"')
        step.parameters["text"]?.let { append(" text=\"").append(it.take(60)).append('"') }
        append(
            when {
                step.status != StepStatus.SUCCESS -> " -> FAILED: ${step.failureReason.orEmpty().take(120)}"
                uiChanged == false -> " -> done, but nothing changed on screen"
                else -> " -> done"
            }
        )
    }

    /** 等界面落定:连着两次读到同一棵树就算稳了。没有树可看就不等。 */
    private suspend fun settle() {
        if (uiSnapshotProvider == null || settlePollMs <= 0) return
        delay(settlePollMs * SETTLE_LEAD_POLLS)
        var before = signatureOf(captureSnapshot())
        repeat(SETTLE_MAX_POLLS) {
            delay(settlePollMs)
            val now = signatureOf(captureSnapshot())
            if (now == before) return
            before = now
        }
    }

    /** 把截图失败的具体原因接在给人看的错误信息后面。 */
    private fun withScreenshotReason(message: String): String =
        lastScreenshotError?.let { "$message: $it" } ?: message

    /** Builds a failed [LoopResult] and updates [status] to [LoopStatus.Failed]. */
    private fun terminateFailed(
        sessionId: String,
        instruction: String,
        steps: List<ActionStep> = emptyList(),
        stopReason: String,
        error: String,
        stepIndex: Int,
        failureCode: FailureCode? = null,
        observations: List<StepObservation> = emptyList()
    ): LoopResult {
        GalaxyLogger.log(
            TAG, mapOf(
                "event" to "session_end",
                "session_id" to sessionId,
                "stop_reason" to stopReason,
                "error" to error,
                "step_index" to stepIndex,
                "failure_code" to (failureCode?.token ?: "")
            )
        )
        _status.value = LoopStatus.Failed(sessionId, error, stepIndex)
        return LoopResult(
            sessionId = sessionId,
            instruction = instruction,
            status = STATUS_FAILED,
            steps = steps,
            stopReason = stopReason,
            error = error,
            failureCode = failureCode,
            observations = observations
        )
    }
}
