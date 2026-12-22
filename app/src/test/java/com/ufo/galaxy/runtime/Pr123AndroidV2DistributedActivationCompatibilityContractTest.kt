package com.ufo.galaxy.runtime

import com.ufo.galaxy.agent.AccessibilityExecutor
import com.ufo.galaxy.agent.EdgeExecutor
import com.ufo.galaxy.agent.NoOpImageScaler
import com.ufo.galaxy.data.InMemoryAppSettings
import com.ufo.galaxy.inference.LocalGroundingService
import com.ufo.galaxy.inference.LocalPlannerService
import com.ufo.galaxy.loop.ExecutorBridge
import com.ufo.galaxy.loop.LocalPlanner
import com.ufo.galaxy.loop.LoopController
import com.ufo.galaxy.network.GalaxyWebSocketClient
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * PR-123 — Android V2 Distributed Activation Compatibility Contract tests.
 *
 * Validates:
 * 1. AndroidV2DistributedActivationCompatibilityContract.ActivationIdentityClass(已删除) has 4 values
 *    with the expected wire values.
 * 2. AndroidV2DistributedActivationCompatibilityContract.classify(已删除) returns the correct class
 *    for each combination of taskId / dispatchPlanId / sessionId.
 * 3. AndroidV2DistributedActivationCompatibilityContract.toWireMap(已删除) includes all expected keys.
 * 4. AndroidV2DistributedActivationCompatibilityContract.DISTRIBUTED_ACTIVATION_INVARIANTS(已删除)
 *    all pass.
 * 5. [ReconciliationSignal.dispatchPlanId] field is null by default and carried through factories.
 * 6. [ReconciliationSignal.withDispatchPlanId] attaches / detaches a plan ID and updates payload.
 * 7. [ReconciliationSignal.KEY_DISPATCH_PLAN_ID] is the expected wire key.
 * 8. [RuntimeController.recordDelegatedTaskAccepted] accepts a dispatchPlanId parameter and
 *    the emitted TASK_ACCEPTED signal carries it.
 * 9. [RuntimeController.publishTaskResult] emits TASK_RESULT with the stored dispatchPlanId.
 * 10. [RuntimeController.publishTaskCancelled] emits TASK_CANCELLED with the stored dispatchPlanId.
 * 11. StabilizationBaseline(已删除) registers android-v2-distributed-activation-compatibility-contract.
 */
class Pr123AndroidV2DistributedActivationCompatibilityContractTest {

    @get:Rule
    val tmpFolder = TemporaryFolder()

    // ─── fakes ────────────────────────────────────────────────────────────────

    private class FakePlannerService : LocalPlannerService {
        override fun loadModel() = true
        override fun unloadModel() {}
        override fun isModelLoaded() = true
        override fun plan(goal: String, constraints: List<String>, screenshotBase64: String?) =
            LocalPlannerService.PlanResult(
                steps = listOf(LocalPlannerService.PlanStep("tap", "tap"))
            )
        override fun replan(
            goal: String,
            constraints: List<String>,
            failedStep: LocalPlannerService.PlanStep,
            error: String,
            screenshotBase64: String?
        ) = LocalPlannerService.PlanResult(steps = emptyList(), error = "no replan")
    }

    private class FakeGrounder : LocalGroundingService {
        override fun loadModel() = true
        override fun unloadModel() {}
        override fun isModelLoaded() = true
        override fun ground(intent: String, screenshotBase64: String, width: Int, height: Int) =
            LocalGroundingService.GroundingResult(x = 540, y = 1170, confidence = 0.9f, element_description = "")
    }

    private class FakeAccessibilityExecutor : AccessibilityExecutor {
        override fun execute(action: AccessibilityExecutor.AccessibilityAction) = true
    }

    private class FakeScreenshotProvider : EdgeExecutor.ScreenshotProvider {
        override fun captureJpeg() = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())
        override fun screenWidth() = 1080
        override fun screenHeight() = 2340
    }

    private fun buildLoopController(): LoopController {
        val modelsDir = tmpFolder.newFolder("models-${System.nanoTime()}")
        return LoopController(
            localPlanner = LocalPlanner(FakePlannerService()),
            executorBridge = ExecutorBridge(
                groundingService = FakeGrounder(),
                accessibilityExecutor = FakeAccessibilityExecutor(),
                imageScaler = NoOpImageScaler()
            ),
            screenshotProvider = FakeScreenshotProvider(),
        )
    }

    private fun buildController(): RuntimeController {
        val client = GalaxyWebSocketClient(
            serverUrl = "ws://localhost:9999",
            crossDeviceEnabled = false
        )
        return RuntimeController(
            webSocketClient = client,
            settings = InMemoryAppSettings(),
            loopController = buildLoopController(),
            registrationTimeoutMs = 100L,
            hostDescriptor = RuntimeHostDescriptor(
                hostId = "host-123",
                deviceId = "Pixel-123",
                deviceRole = "phone",
                formationRole = RuntimeHostDescriptor.FormationRole.PRIMARY,
                participationState = RuntimeHostDescriptor.HostParticipationState.ACTIVE
            )
        )
    }

    // ── 1. ActivationIdentityClass enum values ────────────────────────────────

    // ── 2. classify() ─────────────────────────────────────────────────────────

    // ── 3. toWireMap ──────────────────────────────────────────────────────────

    // ── 4. DISTRIBUTED_ACTIVATION_INVARIANTS ─────────────────────────────────

    // ── 5. ReconciliationSignal.dispatchPlanId default is null ────────────────

    @Test
    fun `taskAccepted signal dispatchPlanId defaults to null`() {
        val signal = ReconciliationSignal.taskAccepted(
            participantId = "p-1",
            taskId = "t-1"
        )
        assertNull(signal.dispatchPlanId)
    }

    @Test
    fun `taskResult signal dispatchPlanId defaults to null`() {
        val signal = ReconciliationSignal.taskResult(
            participantId = "p-1",
            taskId = "t-1"
        )
        assertNull(signal.dispatchPlanId)
    }

    @Test
    fun `taskFailed signal dispatchPlanId defaults to null`() {
        val signal = ReconciliationSignal.taskFailed(
            participantId = "p-1",
            taskId = "t-1"
        )
        assertNull(signal.dispatchPlanId)
    }

    // ── 6. ReconciliationSignal.withDispatchPlanId ────────────────────────────

    @Test
    fun `withDispatchPlanId sets dispatchPlanId field`() {
        val base = ReconciliationSignal.taskAccepted(participantId = "p-1", taskId = "t-1")
        val updated = base.withDispatchPlanId("plan-abc")
        assertEquals("plan-abc", updated.dispatchPlanId)
    }

    @Test
    fun `withDispatchPlanId adds KEY_DISPATCH_PLAN_ID to payload`() {
        val base = ReconciliationSignal.taskResult(participantId = "p-1", taskId = "t-1")
        val updated = base.withDispatchPlanId("plan-xyz")
        assertEquals("plan-xyz", updated.payload[ReconciliationSignal.KEY_DISPATCH_PLAN_ID])
    }

    @Test
    fun `withDispatchPlanId null clears dispatchPlanId field`() {
        val base = ReconciliationSignal.taskAccepted(participantId = "p-1", taskId = "t-1")
            .withDispatchPlanId("plan-1")
        val cleared = base.withDispatchPlanId(null)
        assertNull(cleared.dispatchPlanId)
    }

    @Test
    fun `withDispatchPlanId null removes KEY_DISPATCH_PLAN_ID from payload`() {
        val base = ReconciliationSignal.taskAccepted(participantId = "p-1", taskId = "t-1")
            .withDispatchPlanId("plan-1")
        val cleared = base.withDispatchPlanId(null)
        assertFalse(ReconciliationSignal.KEY_DISPATCH_PLAN_ID in cleared.payload)
    }

    @Test
    fun `withDispatchPlanId preserves other payload fields`() {
        val base = ReconciliationSignal.taskResult(participantId = "p-1", taskId = "t-1")
        val updated = base.withDispatchPlanId("plan-abc")
        // All original payload keys must still be present.
        base.payload.keys.forEach { key ->
            assertTrue("Payload key '$key' was lost by withDispatchPlanId", key in updated.payload)
        }
    }

    // ── 7. KEY_DISPATCH_PLAN_ID constant ──────────────────────────────────────

    @Test
    fun `KEY_DISPATCH_PLAN_ID wire value is dispatch_plan_id`() {
        assertEquals("dispatch_plan_id", ReconciliationSignal.KEY_DISPATCH_PLAN_ID)
    }

    // ── 8. RuntimeController — TASK_ACCEPTED carries dispatchPlanId ───────────

    @Test
    fun `recordDelegatedTaskAccepted with dispatchPlanId emits TASK_ACCEPTED with plan id`() =
        runBlocking {
            val controller = buildController()

            // reconciliationSignals 是 replay=0 热流,先以 UNDISPATCHED 订阅再触发,规避订阅-发射竞态。
            val signalJob = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                withTimeoutOrNull(2000) { controller.reconciliationSignals.first() }
            }
            controller.recordDelegatedTaskAccepted(
                taskId = "task-plan-test",
                correlationId = null,
                dispatchPlanId = "plan-001"
            )

            val signal = signalJob.await()
            assertNotNull("Expected TASK_ACCEPTED signal", signal)
            assertEquals(ReconciliationSignal.Kind.TASK_ACCEPTED, signal!!.kind)
            assertEquals("plan-001", signal.dispatchPlanId)
            assertEquals(
                "plan-001",
                signal.payload[ReconciliationSignal.KEY_DISPATCH_PLAN_ID]
            )
        }

    @Test
    fun `recordDelegatedTaskAccepted without dispatchPlanId emits TASK_ACCEPTED with null plan id`() =
        runBlocking {
            val controller = buildController()

            // 同上:先订阅(UNDISPATCHED)再触发,规避热流订阅-发射竞态。
            val signalJob = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                withTimeoutOrNull(2000) { controller.reconciliationSignals.first() }
            }
            controller.recordDelegatedTaskAccepted(taskId = "task-no-plan")

            val signal = signalJob.await()
            assertNotNull("Expected TASK_ACCEPTED signal", signal)
            assertNull(signal!!.dispatchPlanId)
            assertFalse(ReconciliationSignal.KEY_DISPATCH_PLAN_ID in signal.payload)
        }

    // ── 9. RuntimeController — TASK_RESULT carries dispatchPlanId ────────────

    @Test
    fun `publishTaskResult emits TASK_RESULT with stored dispatchPlanId`() = runBlocking {
        val controller = buildController()

        controller.recordDelegatedTaskAccepted(
            taskId = "task-result-plan",
            dispatchPlanId = "plan-result-001"
        )

        // 先以 UNDISPATCHED 订阅(谓词过滤 TASK_RESULT,自然跳过 TASK_ACCEPTED)再触发,
        // 规避 replay=0 热流订阅-发射竞态。
        val signalJob = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            withTimeoutOrNull(2000) {
                controller.reconciliationSignals.first { it.kind == ReconciliationSignal.Kind.TASK_RESULT }
            }
        }
        controller.publishTaskResult("task-result-plan")

        val signal = signalJob.await()
        assertNotNull("Expected TASK_RESULT signal", signal)
        assertEquals(ReconciliationSignal.Kind.TASK_RESULT, signal!!.kind)
        assertEquals("plan-result-001", signal.dispatchPlanId)
        assertEquals(
            "plan-result-001",
            signal.payload[ReconciliationSignal.KEY_DISPATCH_PLAN_ID]
        )
    }

    // ── 10. RuntimeController — TASK_CANCELLED carries dispatchPlanId ─────────

    @Test
    fun `publishTaskCancelled emits TASK_CANCELLED with stored dispatchPlanId`() = runBlocking {
        val controller = buildController()

        controller.recordDelegatedTaskAccepted(
            taskId = "task-cancel-plan",
            dispatchPlanId = "plan-cancel-001"
        )

        // 同上:先订阅(UNDISPATCHED,过滤 TASK_CANCELLED)再触发。
        val signalJob = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            withTimeoutOrNull(2000) {
                controller.reconciliationSignals.first { it.kind == ReconciliationSignal.Kind.TASK_CANCELLED }
            }
        }
        controller.publishTaskCancelled("task-cancel-plan")

        val signal = signalJob.await()
        assertNotNull("Expected TASK_CANCELLED signal", signal)
        assertEquals(ReconciliationSignal.Kind.TASK_CANCELLED, signal!!.kind)
        assertEquals("plan-cancel-001", signal.dispatchPlanId)
    }

    @Test
    fun `publishTaskStatusUpdate emits TASK_STATUS_UPDATE with stored dispatchPlanId`() = runBlocking {
        val controller = buildController()

        controller.recordDelegatedTaskAccepted(
            taskId = "task-status-plan",
            dispatchPlanId = "plan-status-001"
        )

        // 同上:先订阅(UNDISPATCHED,过滤 TASK_STATUS_UPDATE)再触发。
        val signalJob = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            withTimeoutOrNull(2000) {
                controller.reconciliationSignals.first { it.kind == ReconciliationSignal.Kind.TASK_STATUS_UPDATE }
            }
        }
        controller.publishTaskStatusUpdate("task-status-plan", progressDetail = "still-running")

        val signal = signalJob.await()
        assertNotNull("Expected TASK_STATUS_UPDATE signal", signal)
        assertEquals(ReconciliationSignal.Kind.TASK_STATUS_UPDATE, signal!!.kind)
        assertEquals("plan-status-001", signal.dispatchPlanId)
        assertEquals(
            "plan-status-001",
            signal.payload[ReconciliationSignal.KEY_DISPATCH_PLAN_ID]
        )
    }

    // ── 11. StabilizationBaseline registration ────────────────────────────────

    // ── 12. V2_DISTRIBUTED_ACTIVATION_ALIGNMENT_MAP coverage ─────────────────

}
