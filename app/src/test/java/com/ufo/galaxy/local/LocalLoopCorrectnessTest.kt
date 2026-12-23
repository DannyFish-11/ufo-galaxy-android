package com.ufo.galaxy.local

import com.ufo.galaxy.agent.AccessibilityExecutor
import com.ufo.galaxy.agent.NoOpImageScaler
import com.ufo.galaxy.loop.ExecutorBridge
import com.ufo.galaxy.loop.LocalPlanner
import com.ufo.galaxy.loop.LoopController
import com.ufo.galaxy.model.ModelAssetManager
import com.ufo.galaxy.model.noNetworkModelDownloader
import com.ufo.galaxy.runtime.SourceRuntimePosture
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Correctness tests for the local-loop execution pipeline.
 *
 * Tests are organised by the behaviour they validate:
 *
 * 1. **Readiness gating** — [DefaultLocalLoopExecutor] blocks execution when
 *    critical subsystems are unavailable ([LocalLoopState.UNAVAILABLE]).
 * 2. **Happy path** — Successful end-to-end execution with a single-step plan.
 * 3. **Planner fallback** — Rule-based planning when the planner model is absent.
 * 4. **Grounding fallback** — Ladder fallback when primary grounding fails.
 * 5. **Stagnation guards** — Repeated-action and no-UI-change termination.
 * 6. **Timeout termination** — Step-level and goal-level timeout paths.
 * 7. **Failure-code propagation** — Structured [FailureCode] values appear in results.
 *
 * All tests use [LocalLoopScenarioRunner] and the reusable fakes in [LocalLoopTestFakes]
 * so new regression scenarios can be added with minimal boilerplate.
 *
 * To extend this test suite see `docs/LOCAL_LOOP_TESTING.md`.
 */
class LocalLoopCorrectnessTest {

    @get:Rule
    val tmpFolder = TemporaryFolder()

    private val runner by lazy { LocalLoopScenarioRunner(tmpFolder.newFolder("models")) }

    // ── 1. Readiness gating ───────────────────────────────────────────────────

    @Test
    fun `readiness UNAVAILABLE blocks execution and returns STATUS_FAILED`() {
        val result = runner.run(
            LocalLoopScenario(
                name = "readiness-unavailable",
                readinessProvider = FakeReadinessProvider.unavailable()
            )
        )
        assertEquals(
            "UNAVAILABLE readiness must return STATUS_FAILED",
            LocalLoopResult.STATUS_FAILED, result.status
        )
    }

    @Test
    fun `readiness UNAVAILABLE sets stopReason to readiness_unavailable`() {
        val result = runner.run(
            LocalLoopScenario(
                name = "readiness-stop-reason",
                readinessProvider = FakeReadinessProvider.unavailable()
            )
        )
        assertEquals(
            "stopReason must be readiness_unavailable",
            DefaultLocalLoopExecutor.STOP_READINESS_UNAVAILABLE, result.stopReason
        )
    }

    @Test
    fun `readiness UNAVAILABLE returns zero steps`() {
        val result = runner.run(
            LocalLoopScenario(
                name = "readiness-zero-steps",
                readinessProvider = FakeReadinessProvider.unavailable()
            )
        )
        assertEquals("No steps must be executed when blocked", 0, result.stepCount)
    }

    @Test
    fun `readiness UNAVAILABLE error message lists blockers`() {
        val result = runner.run(
            LocalLoopScenario(
                name = "readiness-error-message",
                readinessProvider = FakeReadinessProvider.withBlockers(
                    LocalLoopFailureType.ACCESSIBILITY_SERVICE_DISABLED,
                    LocalLoopFailureType.SCREENSHOT_UNAVAILABLE
                )
            )
        )
        assertNotNull("error must not be null when blocked", result.error)
        assertTrue(
            "error message must mention ACCESSIBILITY_SERVICE_DISABLED",
            result.error!!.contains("ACCESSIBILITY_SERVICE_DISABLED", ignoreCase = true)
        )
    }

    @Test
    fun `readiness DEGRADED does not block execution`() {
        val result = runner.run(
            LocalLoopScenario(
                name = "readiness-degraded-proceeds",
                readinessProvider = FakeReadinessProvider.degraded(),
                // planner not loaded → rule-based fallback → still produces a step
                planner = FakePlannerService.notLoaded()
            )
        )
        // DEGRADED must not block; the loop runs (rule-based path) and succeeds
        assertEquals(
            "DEGRADED readiness must not block — execution should succeed",
            LocalLoopResult.STATUS_SUCCESS, result.status
        )
    }

    @Test
    fun `readiness READY allows normal execution`() {
        val result = runner.run(
            LocalLoopScenario(
                name = "readiness-ready",
                readinessProvider = FakeReadinessProvider.fullyReady()
            )
        )
        assertEquals(LocalLoopResult.STATUS_SUCCESS, result.status)
    }

    // ── 2. Happy path ─────────────────────────────────────────────────────────

    @Test
    fun `happy path single step returns STATUS_SUCCESS`() {
        val result = runner.run(LocalLoopScenario("happy-path-single"))
        assertEquals(LocalLoopResult.STATUS_SUCCESS, result.status)
    }

    @Test
    fun `计划走完但模型没声明达成，停止原因是 plan_exhausted`() {
        // 这条原本断言 task_complete —— 那时「步骤列表到头了」和「目标达成了」是同一个
        // 停止原因。它们是两件事:规划器完全可能给出一份不足以完成任务的计划,每一步都
        // 执行成功,然后循环报"完成"。默认的 fake 计划里没有终止动作,所以这里应当是
        // 无依据的那一种。
        //
        // 判定没变(见下一条):两者仍都是 STATUS_SUCCESS。
        val result = runner.run(LocalLoopScenario("happy-path-stop-reason"))

        assertEquals(LoopController.STOP_PLAN_EXHAUSTED, result.stopReason)
        assertEquals(LocalLoopResult.STATUS_SUCCESS, result.status)
    }

    @Test
    fun `模型声明达成时，停止原因才是 task_complete`() {
        // 上一条的对照组:同一条链路,只是计划末尾多了一个终止动作。
        val result = runner.run(
            LocalLoopScenario(
                name = "happy-path-finish-declared",
                planner = FakePlannerService.multiStep(
                    "tap" to "step one",
                    LoopController.ACTION_FINISH to "目标已达成",
                ),
            )
        )

        assertEquals(LoopController.STOP_TASK_COMPLETE, result.stopReason)
        assertEquals(LocalLoopResult.STATUS_SUCCESS, result.status)
    }

    @Test
    fun `happy path stepCount equals plan step count`() {
        val result = runner.run(
            LocalLoopScenario(
                name = "happy-path-step-count",
                planner = FakePlannerService.multiStep(
                    "tap" to "step one",
                    "tap" to "step two",
                    "tap" to "step three"
                )
            )
        )
        assertEquals("Expected 3 executed steps", 3, result.stepCount)
    }

    @Test
    fun `happy path sessionId is non-empty`() {
        val result = runner.run(LocalLoopScenario("happy-path-session-id"))
        assertTrue("sessionId must not be empty", result.sessionId.isNotEmpty())
    }

    @Test
    fun `happy path instruction is echoed in result`() {
        val instruction = "open the settings menu"
        val result = runner.run(LocalLoopScenario("happy-path-echo", instruction = instruction))
        assertEquals(instruction, result.instruction)
    }

    @Test
    fun `happy path error is null on success`() {
        val result = runner.run(LocalLoopScenario("happy-path-no-error"))
        assertNull("error must be null on success", result.error)
    }

    @Test
    fun `happy path isSuccess is true`() {
        val result = runner.run(LocalLoopScenario("happy-path-is-success"))
        assertTrue("isSuccess must be true", result.isSuccess)
    }

    // ── 3. Planner fallback ───────────────────────────────────────────────────

    @Test
    fun `planner not loaded falls back to rule-based and succeeds`() {
        val result = runner.run(
            LocalLoopScenario(
                name = "planner-not-loaded",
                planner = FakePlannerService.notLoaded(),
                instruction = "tap the login button"
            )
        )
        assertEquals(
            "Rule-based fallback must produce a success result",
            LocalLoopResult.STATUS_SUCCESS, result.status
        )
        assertEquals(1, result.stepCount)
    }

    @Test
    fun `planner not loaded scrolls correctly via rule-based fallback`() {
        val result = runner.run(
            LocalLoopScenario(
                name = "planner-not-loaded-scroll",
                planner = FakePlannerService.notLoaded(),
                instruction = "scroll down the feed"
            )
        )
        assertEquals(LocalLoopResult.STATUS_SUCCESS, result.status)
    }

    @Test
    fun `replan triggered on step failure succeeds with recovery step`() {
        var callCount = 0
        val customExecutor = object : AccessibilityExecutor {
            override fun execute(
                action: AccessibilityExecutor.AccessibilityAction
            ): Boolean {
                callCount++
                return callCount > 1  // fail first, succeed thereafter
            }
        }
        val result = runner.run(
            LocalLoopScenario(
                name = "replan-on-step-failure",
                planner = FakePlannerService.withReplan(
                    planStep = "tap" to "initial attempt",
                    replanStep = "tap" to "recovery attempt"
                ),
                accessibilityExecutor = customExecutor,
                maxRetriesPerStep = 1
            )
        )
        assertEquals(
            "Replan must produce a success after recovery",
            LocalLoopResult.STATUS_SUCCESS, result.status
        )
    }

    @Test
    fun `replan exhausted returns STATUS_FAILED`() {
        val result = runner.run(
            LocalLoopScenario(
                name = "replan-exhausted",
                planner = FakePlannerService.replanFails(planStep = "tap" to "attempt"),
                accessibilityExecutor = FakeAccessibilityExecutor.alwaysFail(),
                maxRetriesPerStep = 1
            )
        )
        assertEquals(LocalLoopResult.STATUS_FAILED, result.status)
        // 过期断言:PlannerFallbackLadder 的 Stage 4(规则兜底)保证 replan 永不返回空计划,
        // 因此 STOP_REPLAN_FAILED 在当前梯子语义下不可达;"replan 枯竭"实际表现为
        // 兜底恢复步骤反复失败直到单步重试耗尽 → STOP_STEP_EXHAUSTED。
        assertEquals(LoopController.STOP_STEP_EXHAUSTED, result.stopReason)
    }

    @Test
    fun `empty planner plan fails with STOP_PLAN_FAILED`() {
        // When PlannerFallbackLadder exhausts all stages it still falls back to rule-based.
        // To actually exhaust the ladder and get STOP_PLAN_FAILED we need the rule-based
        // step to also fail. Since rule-based always produces a tap step, the accessibility
        // executor must fail and retries must be 0 for the session to fail.
        // This test verifies that a forced empty plan (all ladder stages exhausted) combined
        // with a failed action returns a failed result.
        val result = runner.run(
            LocalLoopScenario(
                name = "planner-empty-all-stages",
                planner = FakePlannerService.alwaysEmpty(),
                accessibilityExecutor = FakeAccessibilityExecutor.alwaysFail(),
                maxRetriesPerStep = 0
            )
        )
        assertEquals(LocalLoopResult.STATUS_FAILED, result.status)
        assertNotNull("error must be set on planner/execution failure", result.error)
    }

    // ── 4. Grounding fallback ─────────────────────────────────────────────────

    @Test
    fun `定位失败又没有树时，整条会话如实失败，不许盲点`() {
        // 这条原本断言的是相反的东西:「梯子的兜底级永远能给出坐标,所以执行应当成功」。
        // 那个"兜底"的实现是**返回屏幕正中心**,于是每一次真正的定位失败都变成一次
        // 盲点,再被记成 SUCCESS,任务最后报完成 —— 而屏幕中间可能正好是一条列表项、
        // 一个删除、一次付款确认。那条断言把缺陷本身钉成了契约,现在反过来钉正确形态。
        val executor = FakeAccessibilityExecutor.alwaysSucceed()
        val result = runner.run(
            LocalLoopScenario(
                name = "grounding-fails-no-tree",
                grounder = FakeGroundingService.alwaysFail("grounding service unavailable"),
                planner = FakePlannerService.singleStep("tap", "tap the button"),
                accessibilityExecutor = executor
            )
        )

        assertEquals(
            "定位不出来却报成功 —— 上层会把一次盲点当成任务完成",
            LocalLoopResult.STATUS_FAILED, result.status
        )
        assertNotNull("失败必须带原因", result.error)
    }

    @Test
    fun `没有视觉模型时，无障碍树独自把定位做完`() {
        // 删掉三级猜屏幕中心之后必须仍然成立的那一半:设备上权重没下完 / 服务没起来时,
        // 树是**唯一**的定位依据。这一路在生产接线里一直是接着的
        // (UFOGalaxyApplication 把 AccessibilityUiSnapshotProvider 注入了 ExecutorBridge),
        // 但这个端到端场景运行器此前从不注入,于是从没被端到端测过。
        val result = runner.run(
            LocalLoopScenario(
                name = "tree-only-grounding",
                grounder = FakeGroundingService.alwaysFail("model not loaded"),
                planner = FakePlannerService.singleStep("tap", "设置"),
                uiSnapshot = com.ufo.galaxy.perception.UiStructuredSnapshot(
                    packageName = "com.android.settings",
                    screenWidth = 1080,
                    screenHeight = 2400,
                    elements = listOf(
                        com.ufo.galaxy.perception.UiStructuredSnapshot.UiElement(
                            index = 0, text = "设置", contentDescription = "",
                            className = "android.widget.TextView", clickable = true,
                            left = 400, top = 1800, right = 680, bottom = 1900,
                        )
                    ),
                )
            )
        )

        assertEquals(
            "有精确 bounds 在手却没能完成 —— 没有模型的设备上这是唯一的定位路径",
            LocalLoopResult.STATUS_SUCCESS, result.status
        )
    }

    @Test
    fun `视觉模型没加载又没有树时，同样如实失败`() {
        // 与上面那条同源。这一条原本叫 "grounding model not loaded falls back to
        // heuristic and execution succeeds" —— 断言的是「模型没加载 → 跌到启发式兜底
        // → 执行成功」。那个"启发式"就是点屏幕中心。
        //
        // 权重没下完 / llama-server 还没起来,在真机上是最常见的一种状态。这时候
        // 若没有无障碍树,就是**真的不知道该点哪**;点一下屏幕中间再报成功,
        // 比如实失败糟得多。对照组在上一条:有树时照样做得完。
        val result = runner.run(
            LocalLoopScenario(
                name = "grounding-not-loaded",
                grounder = FakeGroundingService.notLoaded(),
                planner = FakePlannerService.singleStep("tap", "tap the OK button")
            )
        )

        assertEquals(
            "模型没加载、树也没有,却报成功 —— 那一步只可能是盲点",
            LocalLoopResult.STATUS_FAILED, result.status
        )
        assertNotNull("失败必须带原因", result.error)
    }

    @Test
    fun `back action bypasses grounding entirely`() {
        val grounder = FakeGroundingService.alwaysFail("should not be called")
        val result = runner.run(
            LocalLoopScenario(
                name = "back-bypasses-grounding",
                planner = FakePlannerService.singleStep("back", "press back"),
                grounder = grounder
            )
        )
        assertEquals("back action must succeed without grounding", LocalLoopResult.STATUS_SUCCESS, result.status)
        assertEquals("grounding must not be invoked for back action", 0, grounder.groundCallCount)
    }

    // ── 5. Stagnation guards ──────────────────────────────────────────────────

    @Test
    fun `repeated identical action triggers stagnation termination`() {
        // Same action repeated > maxRepeatedSameAction times triggers stagnation.
        val detector = StagnationDetector(maxRepeatedSameAction = 2, maxNoUiChangeSteps = 999)
        val result = runner.run(
            LocalLoopScenario(
                name = "stagnation-repeated-action",
                planner = FakePlannerService.multiStep(
                    "tap" to "same intent",
                    "tap" to "same intent",
                    "tap" to "same intent",
                    "tap" to "same intent"
                ),
                stagnationDetector = detector,
                maxSteps = 10
            )
        )
        assertEquals(LocalLoopResult.STATUS_FAILED, result.status)
        assertEquals(LoopController.STOP_STAGNATION, result.stopReason)
    }

    @Test
    fun `no-UI-change stagnation terminates the session`() {
        // When every post-action screenshot is identical the StagnationDetector fires.
        val detector = StagnationDetector(maxNoUiChangeSteps = 3, maxRepeatedSameAction = 999)
        val result = runner.run(
            LocalLoopScenario(
                name = "stagnation-no-ui-change",
                planner = FakePlannerService.multiStep(
                    "tap" to "step A",
                    "tap" to "step B",
                    "tap" to "step C",
                    "tap" to "step D"
                ),
                screenshotProvider = FakeScreenshotProvider.noChange(),
                stagnationDetector = detector,
                maxSteps = 10
            )
        )
        assertEquals(LocalLoopResult.STATUS_FAILED, result.status)
        assertEquals(LoopController.STOP_STAGNATION, result.stopReason)
    }

    @Test
    fun `stagnation result has non-null error message`() {
        val detector = StagnationDetector(maxRepeatedSameAction = 1, maxNoUiChangeSteps = 999)
        val result = runner.run(
            LocalLoopScenario(
                name = "stagnation-error-message",
                planner = FakePlannerService.multiStep(
                    "tap" to "same",
                    "tap" to "same"
                ),
                stagnationDetector = detector
            )
        )
        assertNotNull("error must not be null on stagnation", result.error)
    }

    // ── 6. Timeout termination ────────────────────────────────────────────────

    @Test
    fun `step timeout terminates session with STOP_STEP_TIMEOUT`() {
        // The accessibility executor introduces a 15 ms delay; stepTimeoutMs = 5 ms.
        // By the time the bridge finishes, the elapsed time exceeds the step budget.
        val result = runner.run(
            LocalLoopScenario(
                name = "step-timeout",
                planner = FakePlannerService.multiStep("tap" to "slow tap"),
                accessibilityExecutor = FakeAccessibilityExecutor.slow(delayMs = 15L),
                stepTimeoutMs = 5L
            )
        )
        assertEquals(LocalLoopResult.STATUS_FAILED, result.status)
        assertEquals(
            "stopReason must be step_timeout",
            LoopController.STOP_STEP_TIMEOUT, result.stopReason
        )
    }

    @Test
    fun `goal timeout terminates session with STOP_GOAL_TIMEOUT`() {
        // 5 steps, each with a 10 ms delay; goal timeout = 5 ms.
        // The goal timer starts before step 1; by step 2 the goal timeout fires.
        val result = runner.run(
            LocalLoopScenario(
                name = "goal-timeout",
                planner = FakePlannerService.multiStep(
                    "tap" to "s1", "tap" to "s2",
                    "tap" to "s3", "tap" to "s4"
                ),
                accessibilityExecutor = FakeAccessibilityExecutor.slow(delayMs = 10L),
                goalTimeoutMs = 5L
            )
        )
        assertEquals(LocalLoopResult.STATUS_FAILED, result.status)
        assertEquals(
            "stopReason must be goal_timeout",
            LoopController.STOP_GOAL_TIMEOUT, result.stopReason
        )
    }

    @Test
    fun `timeout result has non-null error message`() {
        val result = runner.run(
            LocalLoopScenario(
                name = "timeout-error-message",
                planner = FakePlannerService.multiStep("tap" to "tap"),
                accessibilityExecutor = FakeAccessibilityExecutor.slow(delayMs = 15L),
                stepTimeoutMs = 5L
            )
        )
        assertNotNull("error must not be null on timeout", result.error)
    }

    // ── 7. Failure-code propagation ───────────────────────────────────────────

    @Test
    fun `screenshot failure propagates STOP_SCREENSHOT_FAILED`() {
        val result = runner.run(
            LocalLoopScenario(
                name = "screenshot-failure",
                screenshotProvider = FakeScreenshotProvider.alwaysFail()
            )
        )
        assertEquals(LocalLoopResult.STATUS_FAILED, result.status)
        assertEquals(LoopController.STOP_SCREENSHOT_FAILED, result.stopReason)
    }

    @Test
    fun `step retries exhausted propagates STOP_STEP_EXHAUSTED`() {
        val result = runner.run(
            LocalLoopScenario(
                name = "step-retries-exhausted",
                accessibilityExecutor = FakeAccessibilityExecutor.alwaysFail(),
                maxRetriesPerStep = 0
            )
        )
        assertEquals(LocalLoopResult.STATUS_FAILED, result.status)
        assertEquals(LoopController.STOP_STEP_EXHAUSTED, result.stopReason)
    }

    @Test
    fun `max steps budget exceeded propagates STOP_MAX_STEPS`() {
        val result = runner.run(
            LocalLoopScenario(
                name = "max-steps-exceeded",
                planner = FakePlannerService.multiStep(
                    *Array(20) { "tap" to "step $it" }
                ),
                maxSteps = 3
            )
        )
        assertEquals(LocalLoopResult.STATUS_FAILED, result.status)
        assertEquals(LoopController.STOP_MAX_STEPS, result.stopReason)
    }

    @Test
    fun `remote task block produces STATUS_CANCELLED with STOP_BLOCKED_BY_REMOTE`() {
        // To test the remote-task block we need direct access to LoopController.
        // Build the pipeline manually and call cancelForRemoteTask() before running.
        val manager = ModelAssetManager(tmpFolder.newFolder("models2"))
        val downloader = noNetworkModelDownloader(manager.modelsDir)
        val loopController = LoopController(
            localPlanner = LocalPlanner(FakePlannerService.singleStep()),
            executorBridge = ExecutorBridge(
                groundingService = FakeGroundingService.alwaysSucceed(),
                accessibilityExecutor = FakeAccessibilityExecutor.alwaysSucceed(),
                imageScaler = NoOpImageScaler()
            ),
            screenshotProvider = FakeScreenshotProvider.varying(),
        )
        loopController.cancelForRemoteTask()

        val executor = DefaultLocalLoopExecutor(
            loopController = loopController,
            readinessProvider = FakeReadinessProvider.fullyReady()
        )
        val result = runBlocking {
            // LocalLoopOptions 默认 posture 为 control_only(PR #533 契约),会在姿态门
            // 处被拒(STATUS_FAILED/posture_control_only),根本走不到远程任务阻断逻辑。
            // 显式声明 JOIN_RUNTIME 以专注验证 remote-task block 语义(与 Scenario 默认一致)。
            executor.execute(
                LocalLoopOptions(
                    "blocked instruction",
                    sourceRuntimePosture = SourceRuntimePosture.JOIN_RUNTIME
                )
            )
        }

        assertEquals(LocalLoopResult.STATUS_CANCELLED, result.status)
        assertEquals(LoopController.STOP_BLOCKED_BY_REMOTE, result.stopReason)
    }

    @Test
    fun `after remote task cleared execution resumes normally`() {
        val manager = ModelAssetManager(tmpFolder.newFolder("models3"))
        val downloader = noNetworkModelDownloader(manager.modelsDir)
        val loopController = LoopController(
            localPlanner = LocalPlanner(FakePlannerService.singleStep()),
            executorBridge = ExecutorBridge(
                groundingService = FakeGroundingService.alwaysSucceed(),
                accessibilityExecutor = FakeAccessibilityExecutor.alwaysSucceed(),
                imageScaler = NoOpImageScaler()
            ),
            screenshotProvider = FakeScreenshotProvider.varying(),
        )
        loopController.cancelForRemoteTask()
        loopController.clearRemoteTaskBlock()

        val executor = DefaultLocalLoopExecutor(
            loopController = loopController,
            readinessProvider = FakeReadinessProvider.fullyReady()
        )
        val result = runBlocking {
            // 同上:默认 control_only 会被姿态门拒绝;显式 JOIN_RUNTIME 才能验证
            // 清除远程任务阻断后本地执行恢复正常。
            executor.execute(
                LocalLoopOptions(
                    "resumed instruction",
                    sourceRuntimePosture = SourceRuntimePosture.JOIN_RUNTIME
                )
            )
        }
        assertEquals(LocalLoopResult.STATUS_SUCCESS, result.status)
    }

    @Test
    fun `what is being done is on disk while it runs and gone when it ends`() {
        val writes = mutableListOf<String>()
        val store = object : com.ufo.galaxy.loop.CarryOn.Store {
            override fun load(): String? = null
            override fun save(text: String) { writes += text }
        }
        val executor = DefaultLocalLoopExecutor(
            loopController = LoopController(
                localPlanner = LocalPlanner(FakePlannerService.singleStep()),
                executorBridge = ExecutorBridge(
                    groundingService = FakeGroundingService.alwaysSucceed(),
                    accessibilityExecutor = FakeAccessibilityExecutor.alwaysSucceed(),
                    imageScaler = NoOpImageScaler()
                ),
                screenshotProvider = FakeScreenshotProvider.varying(),
            ),
            readinessProvider = FakeReadinessProvider.fullyReady(),
            carryOn = com.ufo.galaxy.loop.CarryOn(store)
        )
        val result = runBlocking {
            executor.execute(LocalLoopOptions("打开设置", sourceRuntimePosture = SourceRuntimePosture.JOIN_RUNTIME))
        }
        assertEquals(LocalLoopResult.STATUS_SUCCESS, result.status)
        assertTrue(writes.first().contains("打开设置"))
        assertTrue("走到哪一步要记下来: $writes", writes.any { "\"steps\":[\"" in it })
        assertEquals("[]", writes.last())
    }

    @Test
    fun `failure result has non-empty sessionId for tracing`() {
        val result = runner.run(
            LocalLoopScenario(
                name = "failure-session-id",
                screenshotProvider = FakeScreenshotProvider.alwaysFail()
            )
        )
        assertTrue("sessionId must be non-empty even on failure", result.sessionId.isNotEmpty())
    }

    @Test
    fun `readiness unavailable result has non-empty sessionId`() {
        val result = runner.run(
            LocalLoopScenario(
                name = "readiness-session-id",
                readinessProvider = FakeReadinessProvider.unavailable()
            )
        )
        assertTrue("sessionId must be non-empty", result.sessionId.isNotEmpty())
    }
}
