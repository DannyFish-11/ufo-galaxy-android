package com.ufo.galaxy.agent

import android.util.Log
import com.ufo.galaxy.inference.LlamaServerController
import com.ufo.galaxy.inference.LocalGroundingService
import com.ufo.galaxy.inference.LocalPlannerService
import com.ufo.galaxy.inference.VisionContextBudget
import com.ufo.galaxy.loop.LoopController
import com.ufo.galaxy.observability.GalaxyLogger
import com.ufo.galaxy.observability.TraceContext
import com.ufo.galaxy.protocol.CommandResultPayload
import com.ufo.galaxy.protocol.DeviceGroundingPayload
import com.ufo.galaxy.protocol.DeviceLocalPerceptionPayload
import com.ufo.galaxy.protocol.DevicePerceptionEmissionPayload
import com.ufo.galaxy.protocol.DeviceVisionPayload
import com.ufo.galaxy.protocol.Snapshot
import com.ufo.galaxy.protocol.StepResult
import com.ufo.galaxy.protocol.TaskAssignPayload
import com.ufo.galaxy.protocol.TaskResultPayload
import com.ufo.galaxy.runtime.AndroidCanonicalContinuousIngressBackbone
import com.ufo.galaxy.runtime.DevicePerceptionEmissionSink
import java.util.Base64

/**
 * EdgeExecutor orchestrates the full on-device AIP v3 task execution pipeline:
 *   screenshot → VLM(MAI-UI-2B)planner → VLM grounding → AccessibilityService
 *
 * Uses [LocalPlannerService] and [LocalGroundingService] as pluggable inference
 * backends (同一 llama.cpp 服务承担规划与定位——单模型双职).
 *
 * Architecture constraints:
 *  - All screen coordinates are generated on-device in the grounding stage.
 *    The gateway never supplies x/y values.
 *  - [require_local_agent] == false immediately returns CANCELLED.
 *  - Model readiness is checked before execution; a structured ERROR is returned
 *    when [plannerService] or [groundingService] is not loaded (model gating).
 *  - [max_steps] from [TaskAssignPayload] caps the step budget at all times,
 *    including after replanning.
 *  - Screenshots are optionally downscaled by [imageScaler] before passing to the
 *    grounding engine; returned coordinates are remapped to full-resolution before
 *    dispatching to [AccessibilityExecutor]. Snapshots always use full-resolution.
 *  - All exceptional conditions are mapped to ERROR results; this method never throws.
 *  - [correlation_id] in [TaskResultPayload] is always set to [TaskAssignPayload.task_id].
 *
 * @param screenshotProvider    Captures the current device screen as JPEG bytes.
 * @param plannerService        Unified VLM local planner (llama.cpp).
 * @param groundingService      Unified VLM local grounding engine (同一 llama.cpp 服务).
 * @param accessibilityExecutor Executes resolved actions via Android AccessibilityService.
 * @param imageScaler           Optional scaler for grounding input; defaults to [NoOpImageScaler].
 * @param scaledMaxEdge         Maximum longest edge (px) for grounding input image.
 *                              0 = disabled (full-resolution passed to grounding engine).
 * @param plannerContextSize    规划服务端的上下文窗口(`llama-server -c`)。规划步送图的
 *                              长边由它反推,见 [VisionContextBudget]。
 * @param plannerGenerationReserve 规划一次最多生成多少 token(留给回答的预算)。
 */
class EdgeExecutor(
    private val screenshotProvider: ScreenshotProvider,
    private val plannerService: LocalPlannerService,
    private val groundingService: LocalGroundingService,
    private val accessibilityExecutor: AccessibilityExecutor,
    private val imageScaler: ImageScaler = NoOpImageScaler(),
    private val scaledMaxEdge: Int = 720,
    /**
     * 规划服务端的上下文窗口。默认取 [LlamaServerController.DEFAULT_CONTEXT_SIZE] ——
     * 拉起服务的常量与算预算的常量必须是同一个,否则预算就是对着一个想象中的窗口算的。
     */
    private val plannerContextSize: Int = LlamaServerController.DEFAULT_CONTEXT_SIZE,
    /** 规划一次的生成预算,与 [LocalPlannerService] 实现的 maxTokens 对齐。 */
    private val plannerGenerationReserve: Int = DEFAULT_PLANNER_GENERATION_RESERVE,
    private var perceptionEmissionSink: DevicePerceptionEmissionSink? = null,
    private val continuousIngressProvider: (() -> AndroidCanonicalContinuousIngressBackbone.Snapshot)? = null,
    /**
     * 结构化感知通道(无障碍树快照)。非 null 时与截图同帧采集:元素清单注入
     * 规划/定位 prompt,坐标经 [com.ufo.galaxy.perception.GroundingArbiter] 与视觉
     * 结果综合裁决(同时在场,非兜底)。null(默认)= 纯视觉,行为与引入前一致。
     */
    private val uiSnapshotProvider: com.ufo.galaxy.perception.UiSnapshotProvider? = null,
    /** 闭环里做完一步、看下一眼之前等界面落定多久(毫秒);生产传 [DEFAULT_SETTLE_MS],单测不等。 */
    private val settleMs: Long = 0L
) {

    /**
     * Captures the current device screen as raw JPEG bytes.
     * Returning bytes (not Bitmap) keeps this interface JVM-testable.
     *
     * @throws SecurityException     if screen-capture permission is absent.
     * @throws IllegalStateException if the capture service is unavailable.
     */
    interface ScreenshotProvider {
        /** Returns JPEG-encoded bytes of the current device screen. */
        fun captureJpeg(): ByteArray

        /** Screen width in pixels; 0 if unknown. */
        fun screenWidth(): Int = 0

        /** Screen height in pixels; 0 if unknown. */
        fun screenHeight(): Int = 0
    }

    companion object {
        private const val TAG = "EdgeExecutor"
        const val STATUS_SUCCESS = "success"
        const val STATUS_ERROR = "error"
        const val STATUS_CANCELLED = "cancelled"
        /** Returned when the task exceeded its configured [GoalExecutionPayload.effectiveTimeoutMs]. */
        const val STATUS_TIMEOUT = "timeout"

        /**
         * 规划一次的默认生成预算(token)。与 `AppSettings.plannerMaxTokens` 的默认值一致;
         * 构造方传入实际值时以传入的为准。
         */
        const val DEFAULT_PLANNER_GENERATION_RESERVE = 512
        const val DEFAULT_SETTLE_MS = 600L

        /** 不落在屏幕某一点上的动作:不需要定位,也不该因为定位失败而做不成。 */
        private val NO_GROUNDING_ACTIONS = setOf("type", "back", "home", "open_app")
        private const val PARAM_ELEMENT = "element"
        private const val PARAM_X = "target_x"
        private const val PARAM_Y = "target_y"
    }

    fun setPerceptionEmissionSink(sink: DevicePerceptionEmissionSink?) {
        perceptionEmissionSink = sink
    }

    /**
     * Handles a [TaskAssignPayload] by executing the full local pipeline and
     * returning a [TaskResultPayload]. Never throws; all errors map to ERROR status.
     *
     * Model readiness is checked before any work is started: if [plannerService] or
     * [groundingService] reports [isModelLoaded] == false, an ERROR result is returned
     * immediately with a clear explanation so the caller can surface the issue.
     *
     * [TaskResultPayload.correlation_id] is always set to [taskAssign.task_id].
     */
    fun handleTaskAssign(taskAssign: TaskAssignPayload, deadlineMs: Long = 0L): TaskResultPayload {
        // 真 bug 修复(超时契约从未实现):STATUS_TIMEOUT 只有常量声明,循环里没有任何
        // 截止检查;上游 AutonomousExecutionPipeline 的 withTimeoutOrNull 又包在纯阻塞
        // 调用外(无挂起点),永远打不断 —— 整条链路的"硬超时"实为空话。本参数把
        // GoalExecutionPayload.effectiveTimeoutMs 传进来,在每个步边界协作式判定:
        // 超限即停止点击、上报 STATUS_TIMEOUT。0 = 无截止(兼容既有直调方/测试)。
        val deadlineAt = if (deadlineMs > 0L) System.currentTimeMillis() + deadlineMs else Long.MAX_VALUE
        if (!taskAssign.require_local_agent) {
            return buildResult(
                taskId = taskAssign.task_id,
                status = STATUS_CANCELLED,
                error = "require_local_agent is false"
            )
        }

        // Model readiness gating: fail fast with a structured error if models are not loaded.
        if (!plannerService.isModelLoaded()) {
            return buildResult(
                taskId = taskAssign.task_id,
                status = STATUS_ERROR,
                error = "Model not ready: VLM planner is not loaded. " +
                    "Ensure the inference server is running and loadModel() succeeded."
            )
        }
        if (!groundingService.isModelLoaded()) {
            return buildResult(
                taskId = taskAssign.task_id,
                status = STATUS_ERROR,
                error = "Model not ready: VLM grounding engine is not loaded. " +
                    "Ensure the inference server is running and loadModel() succeeded."
            )
        }

        val accumulatedSteps = mutableListOf<StepResult>()

        GalaxyLogger.log(GalaxyLogger.TAG_TASK_EXEC, mapOf("task_id" to taskAssign.task_id, "max_steps" to taskAssign.max_steps))

        // Capture initial screenshot for planning context.
        // Full-resolution bytes are used for planning (and stored as snapshot);
        // the grounding step will downscale separately per step.
        val initialCapture = captureScreenshot()
            ?: return buildResult(
                taskId = taskAssign.task_id,
                status = STATUS_ERROR,
                error = withScreenshotReason("Screenshot capture failed before planning")
            )
        val (initialFullBytes, initW, initH) = initialCapture
        val initialBase64 = Base64.getEncoder().encodeToString(initialFullBytes)

        val plannerAuthority = LocalPlannerService.classifyAuthority(taskAssign.constraints)
        if (!plannerAuthority.boundary.allowsAutonomousExecution) {
            return buildResult(
                taskId = taskAssign.task_id,
                status = STATUS_ERROR,
                error = "Planning blocked: ${plannerAuthority.reason}",
                steps = accumulatedSteps,
                snapshot = makeSnapshot(initialBase64, initW, initH)
            )
        }

        emitPerception(
            DevicePerceptionEmissionPayload(
                flow_id = taskAssign.task_id,
                task_id = taskAssign.task_id,
                emission_kind = DevicePerceptionEmissionPayload.EMISSION_KIND_ONE_SHOT_VISION_REQUEST,
                perception_stage = DevicePerceptionEmissionPayload.STAGE_PLANNING,
                carrier_semantics = DevicePerceptionEmissionPayload.CARRIER_SEMANTICS_VISION_PROBE,
                participation_semantics = DevicePerceptionEmissionPayload.PARTICIPATION_SEMANTICS_ONE_SHOT_REQUEST,
                participates_in_multimodal_main_chain = false,
                screenshot = makeSnapshot(initialBase64, initW, initH),
                vision_payload = DeviceVisionPayload(
                    prompt_text = taskAssign.goal,
                    request_reason = "planner_context",
                    screenshot_ref = "planning_${taskAssign.task_id.take(8)}",
                    image_width = initW,
                    image_height = initH
                ),
                local_perception_payload = DeviceLocalPerceptionPayload(
                    screen_width = initW,
                    screen_height = initH,
                    capture_present = true,
                    planner_participated = true,
                    grounding_participated = false
                ),
                trace_id = TraceContext.currentTraceId(),
                dispatch_trace_id = TraceContext.currentDispatchTraceId(),
                source_component = "EdgeExecutor"
            )
        )

        val ingressSnapshot = continuousIngressProvider?.invoke()
        val planningBehavior = ingressSnapshot?.mainlineBehavior()
            ?: AndroidCanonicalContinuousIngressBackbone.MainlineBehavior.ONE_SHOT_PREPARATION
        val planningConstraints = applyContinuousIngressPlanningConstraints(
            constraints = taskAssign.constraints,
            behavior = planningBehavior
        )

        // 双通道:同帧采集无障碍树元素清单注入规划 prompt(采集失败 = null,纯视觉)。
        val planUiSnapshot = uiSnapshotProvider?.capture()
        val planStructuredContext = planUiSnapshot?.toPromptBlock()
        // 真 bug 修复(规划输入没有预算):此前这里把**全分辨率**截图的 base64 直接送进
        // 规划器,而服务端 `-c` 恒 4096。实测(见 VisionContextBudgetTest):1080×2400 原图
        // = 3230 个视觉 token,而文本按 0 算的视觉预算是 3456 —— 塞得进,但只剩 **226 个
        // token** 留给目标与无障碍树元素清单,任何真实的元素清单都会超;1440×3200 原图
        // = 5814,直接装不下。而全链路没有任何一处数过、卡过、截过这个数,溢出表现为
        // "模型忽然不听话"(prompt 被静默截断)而不是一个明确的失败。
        // 改为按服务端窗口反推长边(封顶 1536 → 1296 token,给文本留 2160)。
        val planningInput = scaleForPlanningInput(
            jpegBytes = initialFullBytes,
            fullWidth = initW,
            fullHeight = initH,
            structuredContext = planStructuredContext,
            goal = taskAssign.goal,
            constraints = planningConstraints
        )
        // 会逐步决定的后端走闭环:看一眼、做一步、再看一眼;不会的(返回 null)一次排完。
        // 与本地循环([com.ufo.galaxy.loop.LoopController])同一个问法,中心派来的和人直接说的一样做。
        val history = mutableListOf<String>()
        val firstStep = plannerService.nextStep(
            taskAssign.goal, planningConstraints, history, planningInput, planStructuredContext
        )?.takeIf { it.steps.isNotEmpty() }?.let { r -> r.copy(steps = listOf(aimed(r.steps[0], planUiSnapshot))) }
        val closedLoop = firstStep != null
        val planResult = firstStep ?: plannerService.plan(
            goal = taskAssign.goal,
            constraints = planningConstraints,
            screenshotBase64 = planningInput,
            structuredContext = planStructuredContext
        )
        if (planResult.error != null || planResult.steps.isEmpty()) {
            return buildResult(
                taskId = taskAssign.task_id,
                status = STATUS_ERROR,
                error = "Planning failed: ${planResult.error ?: "no steps produced"}",
                steps = accumulatedSteps,
                snapshot = makeSnapshot(initialBase64, initW, initH)
            )
        }

        var planSteps = planResult.steps
        var stepIndex = 0
        var stepsConsumed = 0
        var lastSnapshotBase64: String? = initialBase64
        var lastW = initW
        var lastH = initH

        // stepsConsumed tracks total steps across the initial plan and any replans.
        // max_steps caps the total budget regardless of how many times replanning occurs.

        var failuresInARow = 0
        while (stepIndex < planSteps.size &&
            (stepsConsumed < taskAssign.max_steps ||
                planSteps[stepIndex].action_type == LoopController.ACTION_FINISH)
        ) {
            // 步边界截止检查:超限立即停手(不再截屏/推理/点击),诚实上报 TIMEOUT。
            if (System.currentTimeMillis() >= deadlineAt) {
                return buildResult(
                    taskId = taskAssign.task_id,
                    status = STATUS_TIMEOUT,
                    error = "Task deadline exceeded (${deadlineMs}ms) after $stepsConsumed step(s)",
                    steps = accumulatedSteps,
                    snapshot = makeSnapshot(lastSnapshotBase64, lastW, lastH)
                )
            }
            val step = planSteps[stepIndex]
            // 终止动作不是一次操作:此前 finish 会照常去定位、再落成一次点击 —— 目标刚达成,又在屏幕上多点了一下
            if (step.action_type == LoopController.ACTION_FINISH) {
                stepIndex = planSteps.size
                break
            }
            if (step.action_type == LoopController.ACTION_GIVE_UP) {
                return buildResult(
                    taskId = taskAssign.task_id,
                    status = STATUS_ERROR,
                    error = step.intent.trim().ifEmpty { "看过屏幕,这件事在手机上做不了" },
                    steps = accumulatedSteps,
                    snapshot = makeSnapshot(lastSnapshotBase64, lastW, lastH)
                )
            }
            val stepId = (stepsConsumed + 1).toString()
            val stepStart = System.currentTimeMillis()

            // Capture full-resolution screenshot for this step.
            // Snapshot always stores the full-resolution image.
            val stepCapture = captureScreenshot()
            if (stepCapture == null) {
                accumulatedSteps.add(
                    StepResult(step_id = stepId, action = step.action_type, success = false,
                        error = withScreenshotReason("Screenshot capture failed"))
                )
                return buildResult(
                    taskId = taskAssign.task_id,
                    status = STATUS_ERROR,
                    error = withScreenshotReason("Screenshot capture failed at step $stepId"),
                    steps = accumulatedSteps,
                    snapshot = makeSnapshot(lastSnapshotBase64, lastW, lastH)
                )
            }
            val (fullJpegBytes, screenW, screenH) = stepCapture
            val fullBase64 = Base64.getEncoder().encodeToString(fullJpegBytes)
            lastSnapshotBase64 = fullBase64
            lastW = screenW
            lastH = screenH

            // Downscale the screenshot for the grounding engine to reduce latency / memory.
            // Coordinates returned by the grounding engine are in the scaled coordinate space
            // and must be remapped to full-resolution before dispatch to AccessibilityService.
            val scaledForGrounding = imageScaler.scaleToMaxEdge(
                jpegBytes = fullJpegBytes,
                fullWidth = screenW,
                fullHeight = screenH,
                maxEdge = scaledMaxEdge
            )

            // Grounding: intent + (scaled) screenshot → on-device coordinates in scaled space
            // 双通道:与本步截图同帧采集树快照;元素清单注入定位 prompt(结构化通道),
            // 坐标裁决在重映射回全分辨率后由 GroundingArbiter 综合两路证据完成。
            val stepUiSnapshot = uiSnapshotProvider?.capture()
            // 真 bug 修复(坐标空间混用):定位 prompt 里的截图是缩放图
            // (scaledWidth×scaledHeight),而树快照 bounds 是屏幕全分辨率像素。
            // 此前把全分辨率元素中心原样注入,模型看到的"已知元素坐标"与
            // "Screenshot size" 不同空间,极易复读全分辨率坐标 → 被钳位到缩放图
            // 边缘 → remap 后系统性偏移。注入前先把快照换算到缩放图空间;
            // 仲裁(GroundingArbiter)仍用全分辨率快照,与 remap 后的视觉坐标同空间。
            val direct = directTarget(step)
            val grounding = direct ?: groundingService.ground(
                intent = step.intent,
                screenshotBase64 = scaledForGrounding.scaledJpegBase64,
                width = scaledForGrounding.scaledWidth,
                height = scaledForGrounding.scaledHeight,
                structuredContext = stepUiSnapshot
                    ?.scaledTo(scaledForGrounding.scaledWidth, scaledForGrounding.scaledHeight)
                    ?.toPromptBlock()
            )
            val screenshotRef = "step${stepId}_${taskAssign.task_id.take(8)}"
            // 视觉失败先问结构化通道:树有强匹配候选即救场(tree_rescue,坐标本就是
            // 全分辨率),步骤继续而不是整任务报错;树也给不出才走原错误流程。
            val treeRescue = if (grounding.error != null) {
                com.ufo.galaxy.perception.GroundingArbiter.fuse(step.intent, grounding, stepUiSnapshot)
                    .takeIf { it.source == com.ufo.galaxy.perception.GroundingArbiter.SOURCE_TREE_RESCUE }
            } else null
            if (grounding.error != null && treeRescue == null) {
                emitPerception(
                    DevicePerceptionEmissionPayload(
                        flow_id = taskAssign.task_id,
                        task_id = taskAssign.task_id,
                        emission_kind = DevicePerceptionEmissionPayload.EMISSION_KIND_MULTIMODAL_PARTICIPATION_SIGNAL,
                        perception_stage = DevicePerceptionEmissionPayload.STAGE_GROUNDING,
                        carrier_semantics = DevicePerceptionEmissionPayload.CARRIER_SEMANTICS_MULTIMODAL_MAIN_CHAIN,
                        participation_semantics = DevicePerceptionEmissionPayload.PARTICIPATION_SEMANTICS_MAIN_CHAIN_INPUT,
                        participates_in_multimodal_main_chain = true,
                        step_index = stepsConsumed,
                        screenshot = makeSnapshot(fullBase64, screenW, screenH),
                        vision_payload = DeviceVisionPayload(
                            prompt_text = step.intent,
                            request_reason = "grounding_resolution",
                            screenshot_ref = screenshotRef,
                            image_width = screenW,
                            image_height = screenH
                        ),
                        grounding_payload = DeviceGroundingPayload(
                            intent = step.intent,
                            input_width = scaledForGrounding.scaledWidth,
                            input_height = scaledForGrounding.scaledHeight,
                            error = grounding.error
                        ),
                        local_perception_payload = DeviceLocalPerceptionPayload(
                            screen_width = screenW,
                            screen_height = screenH,
                            capture_present = true,
                            planner_participated = true,
                            grounding_participated = true
                        ),
                        trace_id = TraceContext.currentTraceId(),
                        dispatch_trace_id = TraceContext.currentDispatchTraceId(),
                        source_component = "EdgeExecutor"
                    )
                )
                accumulatedSteps.add(
                    StepResult(step_id = stepId, action = step.action_type, success = false,
                        error = grounding.error,
                        snapshot = makeSnapshot(fullBase64, screenW, screenH))
                )
                return buildResult(
                    taskId = taskAssign.task_id,
                    status = STATUS_ERROR,
                    error = "Grounding failed at step $stepId: ${grounding.error}",
                    steps = accumulatedSteps,
                    snapshot = makeSnapshot(fullBase64, screenW, screenH)
                )
            }

            // Remap grounding coordinates from scaled space back to full-resolution.
            // This ensures AccessibilityService receives pixel-accurate coordinates
            // regardless of what resolution was passed to the grounding engine.
            // 综合裁决必须在全分辨率空间进行:视觉坐标先重映射,树 bounds 本就是
            // 屏幕绝对像素,两路证据同空间后交仲裁器(一致加信、强树候选可纠偏、
            // 视觉失败树救场;树缺席时原样透传视觉结果)。
            val remappedGrounding = direct ?: treeRescue?.result
                ?: com.ufo.galaxy.perception.GroundingArbiter.fuse(
                    intent = step.intent,
                    vlm = grounding.copy(
                        x = remapCoord(grounding.x, scaledForGrounding.scaledWidth, screenW),
                        y = remapCoord(grounding.y, scaledForGrounding.scaledHeight, screenH)
                    ),
                    snapshot = stepUiSnapshot
                ).result
            emitPerception(
                DevicePerceptionEmissionPayload(
                    flow_id = taskAssign.task_id,
                    task_id = taskAssign.task_id,
                    emission_kind = DevicePerceptionEmissionPayload.EMISSION_KIND_MULTIMODAL_PARTICIPATION_SIGNAL,
                    perception_stage = DevicePerceptionEmissionPayload.STAGE_GROUNDING,
                    carrier_semantics = DevicePerceptionEmissionPayload.CARRIER_SEMANTICS_MULTIMODAL_MAIN_CHAIN,
                    participation_semantics = DevicePerceptionEmissionPayload.PARTICIPATION_SEMANTICS_MAIN_CHAIN_INPUT,
                    participates_in_multimodal_main_chain = true,
                    step_index = stepsConsumed,
                    screenshot = makeSnapshot(fullBase64, screenW, screenH),
                    vision_payload = DeviceVisionPayload(
                        prompt_text = step.intent,
                        request_reason = "grounding_resolution",
                        screenshot_ref = screenshotRef,
                        image_width = screenW,
                        image_height = screenH
                    ),
                    // 上报仲裁后的最终定位(全分辨率):双通道裁决结果才是真正下发
                    // 执行的坐标,遥测必须与执行一致。
                    grounding_payload = DeviceGroundingPayload(
                        intent = step.intent,
                        input_width = scaledForGrounding.scaledWidth,
                        input_height = scaledForGrounding.scaledHeight,
                        result_x = remappedGrounding.x,
                        result_y = remappedGrounding.y,
                        confidence = remappedGrounding.confidence,
                        element_description = remappedGrounding.element_description
                    ),
                    local_perception_payload = DeviceLocalPerceptionPayload(
                        screen_width = screenW,
                        screen_height = screenH,
                        capture_present = true,
                        planner_participated = true,
                        grounding_participated = true
                    ),
                    trace_id = TraceContext.currentTraceId(),
                    dispatch_trace_id = TraceContext.currentDispatchTraceId(),
                    source_component = "EdgeExecutor"
                )
            )

            // Execute accessibility action with full-resolution coordinates
            val actionSuccess = try {
                val action = resolveAction(step, remappedGrounding)
                accessibilityExecutor.execute(action)
            } catch (e: Exception) {
                accumulatedSteps.add(
                    StepResult(step_id = stepId, action = step.action_type, success = false,
                        error = "Execution error: ${e.message}",
                        snapshot = makeSnapshot(fullBase64, screenW, screenH))
                )
                return buildResult(
                    taskId = taskAssign.task_id,
                    status = STATUS_ERROR,
                    error = "Execution failed at step $stepId: ${e.message}",
                    steps = accumulatedSteps,
                    snapshot = makeSnapshot(fullBase64, screenW, screenH)
                )
            }

            accumulatedSteps.add(
                StepResult(
                    step_id = stepId,
                    action = step.action_type,
                    success = actionSuccess,
                    snapshot = makeSnapshot(fullBase64, screenW, screenH),
                    latency_ms = System.currentTimeMillis() - stepStart,
                    snapshot_ref = "step${stepId}_${taskAssign.task_id.take(8)}"
                )
            )
            stepsConsumed++

            if (closedLoop) {
                failuresInARow = if (actionSuccess) 0 else failuresInARow + 1
                history += "$stepId. ${step.action_type} \"${step.intent.take(80)}\" -> " +
                    if (actionSuccess) "done" else "FAILED"
                val next = if (failuresInARow > LoopController.DEFAULT_MAX_RETRIES) null
                    else lookAndDecide(taskAssign.goal, planningConstraints, history)
                if (next == null) {
                    return buildResult(
                        taskId = taskAssign.task_id,
                        status = STATUS_ERROR,
                        error = if (actionSuccess) "第 $stepId 步之后,本地模型没答上来下一步做什么"
                            else "连着 $failuresInARow 步没做成:${step.action_type} ${step.intent.take(60)}",
                        steps = accumulatedSteps,
                        snapshot = makeSnapshot(fullBase64, screenW, screenH)
                    )
                }
                planSteps = listOf(next)
                stepIndex = 0
                continue
            }

            if (!actionSuccess) {
                // 重规划与首次规划走同一套预算 —— 此前这里同样送全分辨率原图。
                val replanResult = plannerService.replan(
                    goal = taskAssign.goal,
                    constraints = taskAssign.constraints,
                    failedStep = step,
                    error = "action returned false",
                    screenshotBase64 = scaleForPlanningInput(
                        jpegBytes = fullJpegBytes,
                        fullWidth = screenW,
                        fullHeight = screenH,
                        structuredContext = stepUiSnapshot?.toPromptBlock(),
                        goal = taskAssign.goal,
                        constraints = taskAssign.constraints
                    )
                )
                if (replanResult.error != null || replanResult.steps.isEmpty()) {
                    return buildResult(
                        taskId = taskAssign.task_id,
                        status = STATUS_ERROR,
                        error = "Replan failed at step $stepId: ${replanResult.error ?: "no steps produced"}",
                        steps = accumulatedSteps,
                        snapshot = makeSnapshot(fullBase64, screenW, screenH)
                    )
                }
                planSteps = replanResult.steps
                stepIndex = 0
                continue
            }

            stepIndex++
        }

        // 真 bug 修复(逻辑死路/结果语义):此前无论是"计划全部执行完"还是
        // "step 预算耗尽但计划还有剩余步骤",一律上报 SUCCESS —— 目标未完成却让
        // 网关/聚合侧误判任务成功(LoopController 对同一情形上报 max_steps_reached
        // 失败,两条路径语义相互矛盾)。预算耗尽且仍有未执行步骤时如实上报 ERROR。
        val budgetExhausted = stepIndex < planSteps.size && stepsConsumed >= taskAssign.max_steps
        return buildResult(
            taskId = taskAssign.task_id,
            status = if (budgetExhausted) STATUS_ERROR else STATUS_SUCCESS,
            error = if (budgetExhausted) {
                "Max step budget (${taskAssign.max_steps}) reached with ${planSteps.size - stepIndex} plan step(s) remaining"
            } else null,
            steps = accumulatedSteps,
            snapshot = makeSnapshot(lastSnapshotBase64, lastW, lastH)
        )
    }

    /**
     * Builds a [CommandResultPayload] for a single completed or failed step.
     * [correlation_id] is set to [taskId] per AIP v3 protocol.
     */
    fun buildCommandResult(
        taskId: String,
        stepId: String,
        action: String,
        success: Boolean,
        error: String? = null,
        snapshotBase64: String? = null,
        screenWidth: Int = 0,
        screenHeight: Int = 0
    ): CommandResultPayload = CommandResultPayload(
        task_id = taskId,
        step_id = stepId,
        action = action,
        status = if (success) STATUS_SUCCESS else STATUS_ERROR,
        error = error,
        snapshot = makeSnapshot(snapshotBase64, screenWidth, screenHeight)
    )

    /**
     * 最近一次截图失败的原因;成功后清空。
     *
     * 与 [com.ufo.galaxy.loop.LoopController] 里那份同源:此前这里 catch 完直接
     * `null`,provider 抛出的原因(撞节流 / FLAG_SECURE 窗口 / 能力位被吊销,处置完全
     * 不同)在这一层被丢干净,任务只报一句 `Screenshot capture failed`。
     *
     * 本类与 LoopController 一样是**单任务**执行体,`@Volatile` 只保证跨线程可见。
     */
    @Volatile
    private var lastScreenshotError: String? = null

    /** 把截图失败的具体原因接在给人看的错误信息后面。 */
    private fun withScreenshotReason(message: String): String =
        lastScreenshotError?.let { "$message: $it" } ?: message

    private fun captureScreenshot(): Triple<ByteArray, Int, Int>? {
        return try {
            val jpegBytes = screenshotProvider.captureJpeg()
            lastScreenshotError = null
            Triple(jpegBytes, screenshotProvider.screenWidth(), screenshotProvider.screenHeight())
        } catch (e: Exception) {
            lastScreenshotError = e.message ?: e::class.java.simpleName
            null
        }
    }

    /**
     * 规划步送图:长边按本次调用的实际预算反推,见 [scaleForPlanning]。
     * 预算不足以支撑最小可读尺寸时不送图(返回 null),让规划器只凭元素清单工作。
     */
    private fun scaleForPlanningInput(
        jpegBytes: ByteArray,
        fullWidth: Int,
        fullHeight: Int,
        structuredContext: String?,
        goal: String,
        constraints: List<String>
    ): String? {
        val planned = imageScaler.scaleForPlanning(
            jpegBytes = jpegBytes,
            fullWidth = fullWidth,
            fullHeight = fullHeight,
            contextSize = plannerContextSize,
            generationReserve = plannerGenerationReserve,
            goal,
            structuredContext,
            constraints.joinToString(" ")
        )
        GalaxyLogger.log(
            TAG, mapOf(
                "event" to if (planned.hasImage) "planning_image_budgeted" else "planning_image_dropped",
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

    /** 闭环里做完一步之后:等界面落定,看一眼,问模型下一步。看不到屏幕或没答上来是 null。 */
    private fun lookAndDecide(
        goal: String,
        constraints: List<String>,
        history: List<String>
    ): LocalPlannerService.PlanStep? {
        if (settleMs > 0) Thread.sleep(settleMs)
        val (jpeg, w, h) = captureScreenshot() ?: return null
        val snapshot = uiSnapshotProvider?.capture()
        val elements = snapshot?.toPromptBlock()
        val image = scaleForPlanningInput(jpeg, w, h, elements, goal, constraints + history)
        return plannerService.nextStep(goal, constraints, history, image, elements)?.steps?.firstOrNull()
            ?.let { aimed(it, snapshot) }
    }

    /** 模型从元素清单里选了编号:此刻就换成那个元素的中心点(清单一变编号就不作数了),执行时不再定位。 */
    private fun aimed(
        step: LocalPlannerService.PlanStep,
        snapshot: com.ufo.galaxy.perception.UiStructuredSnapshot?
    ): LocalPlannerService.PlanStep {
        val index = step.parameters[PARAM_ELEMENT]?.toIntOrNull()
        val e = snapshot?.elements?.firstOrNull { it.index == index } ?: return step
        return step.copy(parameters = step.parameters + mapOf(PARAM_X to "${e.centerX}", PARAM_Y to "${e.centerY}"))
    }

    /** 这一步不用问定位:动作本身没有落点,或落点已经定好([aimed])。要定位的返回 null。 */
    private fun directTarget(step: LocalPlannerService.PlanStep): LocalGroundingService.GroundingResult? {
        val x = step.parameters[PARAM_X]?.toIntOrNull()
        val y = step.parameters[PARAM_Y]?.toIntOrNull()
        return when {
            step.action_type in NO_GROUNDING_ACTIONS -> LocalGroundingService.GroundingResult(0, 0, 1f, "")
            x != null && y != null -> LocalGroundingService.GroundingResult(x, y, 0.9f, step.intent)
            else -> null
        }
    }

    /**
     * Remaps a coordinate from scaled-image space to full-resolution space.
     * Returns [coordInScaled] unchanged if [scaledDim] is zero (no valid scale available).
     */
    private fun remapCoord(coordInScaled: Int, scaledDim: Int, fullDim: Int): Int {
        if (scaledDim <= 0 || fullDim <= 0) return coordInScaled
        return Math.round(coordInScaled.toFloat() * fullDim.toFloat() / scaledDim.toFloat())
    }

    private fun resolveAction(
        step: LocalPlannerService.PlanStep,
        grounding: LocalGroundingService.GroundingResult
    ): AccessibilityExecutor.AccessibilityAction = when (step.action_type) {
        "tap" -> AccessibilityExecutor.AccessibilityAction.Tap(grounding.x, grounding.y)
        "scroll" -> AccessibilityExecutor.AccessibilityAction.Scroll(
            grounding.x, grounding.y,
            step.parameters.getOrDefault("direction", "down")
        )
        // 与本地闭环走同一个解析:同一份计划在两条执行路径上必须做同一件事。
        // 这里没有 intent 兜底 —— 跨设备路径上 text 缺了就是缺了,填一句意图描述
        // 进输入框比什么都不填更糟。
        "type" -> AccessibilityExecutor.AccessibilityAction.TypeText.from(step.parameters)
        "open_app" -> AccessibilityExecutor.AccessibilityAction.OpenApp(
            step.parameters.getOrDefault("package", "")
        )
        "back" -> AccessibilityExecutor.AccessibilityAction.Back
        "home" -> AccessibilityExecutor.AccessibilityAction.Home
        else -> AccessibilityExecutor.AccessibilityAction.Tap(grounding.x, grounding.y)
    }

    private fun makeSnapshot(base64: String?, width: Int, height: Int): Snapshot? {
        if (base64 == null) return null
        return Snapshot(data = base64, width = width, height = height)
    }

    private fun emitPerception(payload: DevicePerceptionEmissionPayload) {
        try {
            perceptionEmissionSink?.onEmission(payload)
        } catch (e: Exception) {
            Log.w(TAG, "Perception emission sink error: ${e.message}")
        }
    }

    private fun applyContinuousIngressPlanningConstraints(
        constraints: List<String>,
        behavior: AndroidCanonicalContinuousIngressBackbone.MainlineBehavior
    ): List<String> {
        val appended = LinkedHashSet(constraints)
        val requiresContinuousContext =
            behavior == AndroidCanonicalContinuousIngressBackbone.MainlineBehavior.CONTINUOUS_CONTEXT_PREPARATION ||
                behavior == AndroidCanonicalContinuousIngressBackbone.MainlineBehavior.STREAM_FUSED_CONTINUOUS_PREPARATION
        if (requiresContinuousContext &&
            !appended.contains(AndroidCanonicalContinuousIngressBackbone.CONSTRAINT_CONTINUOUS_INGRESS_CONTEXT_READY)
        ) {
            appended += AndroidCanonicalContinuousIngressBackbone.CONSTRAINT_CONTINUOUS_INGRESS_CONTEXT_READY
        }
        if (behavior == AndroidCanonicalContinuousIngressBackbone.MainlineBehavior.STREAM_FUSED_CONTINUOUS_PREPARATION &&
            !appended.contains(AndroidCanonicalContinuousIngressBackbone.CONSTRAINT_STREAM_FUSION_READY)
        ) {
            appended += AndroidCanonicalContinuousIngressBackbone.CONSTRAINT_STREAM_FUSION_READY
        }
        return appended.toList()
    }

    private fun buildResult(
        taskId: String,
        status: String,
        error: String? = null,
        steps: List<StepResult> = emptyList(),
        snapshot: Snapshot? = null
    ): TaskResultPayload {
        GalaxyLogger.log(GalaxyLogger.TAG_TASK_RETURN, mapOf(
            "task_id" to taskId,
            "status" to status,
            "steps" to steps.size,
            "error" to error
        ))
        return TaskResultPayload(
            task_id = taskId,
            correlation_id = taskId,
            status = status,
            steps = steps,
            error = error,
            snapshot = snapshot
        )
    }
}
