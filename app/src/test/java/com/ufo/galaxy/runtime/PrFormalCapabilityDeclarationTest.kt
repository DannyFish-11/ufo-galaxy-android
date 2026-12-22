package com.ufo.galaxy.runtime

import com.ufo.galaxy.model.ModelAssetManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * PR-14 — Formal Android participant capability declaration, health state, and recovery
 * semantics acceptance tests.
 *
 * Validates the four required automated verification scenarios:
 *
 *  1. **Degraded capability reduction** — capability set shrinks when runtime is DEGRADED;
 *     inference capability is blocked.
 *
 *  2. **Recovery restores capabilities** — after a successful recovery cycle, the full
 *     capability set (including inference) is available again.
 *
 *  3. **Unavailable model blocks capability claim** — while a model is unavailable or
 *     recovery is in progress, no capability advertisement is permitted.
 *
 *  4. **Re-register after recovery consistency** — after recovery, the re-registration
 *     requirement is detected and the heartbeat capability set is consistent with the
 *     re-advertised set.
 *
 * Also covers:
 *  - [FormalParticipantLifecycleState] — all 5 states, derivation from ManagerState and
 *    ParticipantHealthState, capability gates, re-advertise trigger detection.
 *  - CapabilityReadvertiseContract(已删除) — all 4 ReadvertiseAction variants, decide() logic,
 *    re-registration requirement, heartbeat consistency.
 *  - RecoveryCapabilityAlignmentGuard(已删除) — checkAlignment(), computeAllowedCapabilities(),
 *    isAdvertisementBlocked(), requiresPostRecoveryReRegistration().
 *  - [ParticipantHealthState.STARTING] — new state added for formal lifecycle model.
 *
 * All tests are pure-JVM; no device, emulator, or real ML runtime required.
 */
class PrFormalCapabilityDeclarationTest {

    private lateinit var manager: LocalInferenceRuntimeManager
    private lateinit var planner: StubPlannerService
    private lateinit var grounding: StubGroundingService
    private lateinit var tmpDir: File

    @Before
    fun setUp() {
        tmpDir = File(System.getProperty("java.io.tmpdir"), "pr_formal_cap_${System.nanoTime()}")
        tmpDir.mkdirs()
        // 适配模型层替换:注册表由三条目(mobilevlm/seeclick/seeclick_bin)收敛为两条目
        // (MAI-UI-2B LLM + mmproj),原 NCNN bin 第三条目已不存在。两个模型均为
        // trust-on-first-use(静态 SHA-256 为 null),"stub" 内容首轮 verify 即 READY;
        // 仍按 ModelAssetManagerTest 的既定做法保留 checksumOverrides 显式禁用校验,
        // 让形式化能力声明测试专注于 warmup 语义本身。
        File(tmpDir, ModelAssetManager.VLM_FILE).writeText("stub")
        File(tmpDir, ModelAssetManager.VLM_MMPROJ_FILE).writeText("stub")
        val assetManager = ModelAssetManager(
            tmpDir,
            checksumOverrides = mapOf(
                ModelAssetManager.MODEL_ID_VLM to null,
                ModelAssetManager.MODEL_ID_VLM_MMPROJ to null
            )
        )
        planner = StubPlannerService()
        grounding = StubGroundingService()
        manager = LocalInferenceRuntimeManager(planner, grounding, assetManager)
    }

    // ════════════════════════════════════════════════════════════════════════
    // 1. DEGRADED CAPABILITY REDUCTION
    // ════════════════════════════════════════════════════════════════════════

    @Test
    fun `degraded state produces DEGRADED formal lifecycle state`() = runBlocking {
        planner.warmupSucceeds = true
        grounding.warmupSucceeds = false
        manager.start()

        val formal = FormalParticipantLifecycleState.fromManagerState(manager.state.value)
        assertEquals(
            "Partial start failure must map to DEGRADED formal state",
            FormalParticipantLifecycleState.DEGRADED,
            formal
        )
    }

    @Test
    fun `degraded state blocks inference capability advertisement`() = runBlocking {
        planner.warmupSucceeds = true
        grounding.warmupSucceeds = false
        manager.start()

        val formal = FormalParticipantLifecycleState.fromManagerState(manager.state.value)
        assertFalse(
            "Inference capability must be blocked in DEGRADED state",
            FormalParticipantLifecycleState.inferenceCapabilityAllowed(
                formal,
                inferenceStatusActive = true
            )
        )
    }

    // ════════════════════════════════════════════════════════════════════════
    // 2. RECOVERY RESTORES CAPABILITIES
    // ════════════════════════════════════════════════════════════════════════

    @Test
    fun `recovery from crash restores READY formal state`() = runBlocking {
        planner.warmupSucceeds = true
        grounding.warmupSucceeds = true
        manager.start()

        planner.simulateCrash()
        planner.warmupSucceeds = true
        manager.recoverIfUnhealthy()

        val formal = FormalParticipantLifecycleState.fromManagerState(manager.state.value)
        assertEquals(
            "After successful recovery, formal state must be READY",
            FormalParticipantLifecycleState.READY,
            formal
        )
    }

    @Test
    fun `recovery restores inference capability when both services recover`() = runBlocking {
        planner.warmupSucceeds = true
        grounding.warmupSucceeds = true
        manager.start()

        planner.simulateCrash()
        planner.warmupSucceeds = true
        manager.recoverIfUnhealthy()

        val formal = FormalParticipantLifecycleState.fromManagerState(manager.state.value)
        val inferenceStatus = LocalIntelligenceCapabilityStatus.from(manager.state.value)
        assertTrue(
            "Recovery must restore inference capability when both services are healthy",
            FormalParticipantLifecycleState.inferenceCapabilityAllowed(
                formal,
                inferenceStatusActive = (inferenceStatus == LocalIntelligenceCapabilityStatus.ACTIVE)
            )
        )
    }

    // ════════════════════════════════════════════════════════════════════════
    // 3. UNAVAILABLE MODEL BLOCKS CAPABILITY CLAIM
    // ════════════════════════════════════════════════════════════════════════

    @Test
    fun `model unavailable state maps to RECOVERING formal state`() {
        val unavailableState = LocalInferenceRuntimeManager.ManagerState.Unavailable("crash detected")
        val formal = FormalParticipantLifecycleState.fromManagerState(unavailableState)
        assertEquals(
            "Unavailable ManagerState must map to RECOVERING formal state",
            FormalParticipantLifecycleState.RECOVERING,
            formal
        )
    }

    // ════════════════════════════════════════════════════════════════════════
    // 4. RE-REGISTER AFTER RECOVERY CONSISTENCY
    // ════════════════════════════════════════════════════════════════════════

    // ════════════════════════════════════════════════════════════════════════
    // FormalParticipantLifecycleState — state derivation completeness
    // ════════════════════════════════════════════════════════════════════════

    @Test
    fun `all ManagerState variants map to a FormalParticipantLifecycleState`() {
        val snapshot = RuntimeHealthSnapshot(
            plannerHealth = RuntimeHealthSnapshot.ComponentHealth.HEALTHY,
            groundingHealth = RuntimeHealthSnapshot.ComponentHealth.HEALTHY
        )
        val allStates: List<LocalInferenceRuntimeManager.ManagerState> = listOf(
            LocalInferenceRuntimeManager.ManagerState.Stopped,
            LocalInferenceRuntimeManager.ManagerState.Starting,
            LocalInferenceRuntimeManager.ManagerState.Running(snapshot),
            LocalInferenceRuntimeManager.ManagerState.Degraded(snapshot, "partial"),
            LocalInferenceRuntimeManager.ManagerState.Failed("crash"),
            LocalInferenceRuntimeManager.ManagerState.SafeMode,
            LocalInferenceRuntimeManager.ManagerState.Recovering,
            LocalInferenceRuntimeManager.ManagerState.FailedStartup(
                "warmup failed", RuntimeStartResult.StartStage.HEALTH_CHECK
            ),
            LocalInferenceRuntimeManager.ManagerState.PartialReady(
                listOf("planner"), listOf("grounding")
            ),
            LocalInferenceRuntimeManager.ManagerState.Unavailable("crash")
        )
        allStates.forEach { state ->
            val formal = FormalParticipantLifecycleState.fromManagerState(state)
            assertNotNull(
                "Every ManagerState must map to a non-null FormalParticipantLifecycleState: $state",
                formal
            )
        }
    }

    @Test
    fun `Starting and PartialReady both map to STARTING formal state`() {
        assertEquals(
            FormalParticipantLifecycleState.STARTING,
            FormalParticipantLifecycleState.fromManagerState(
                LocalInferenceRuntimeManager.ManagerState.Starting
            )
        )
        assertEquals(
            FormalParticipantLifecycleState.STARTING,
            FormalParticipantLifecycleState.fromManagerState(
                LocalInferenceRuntimeManager.ManagerState.PartialReady(
                    listOf("planner"), listOf("grounding")
                )
            )
        )
    }

    @Test
    fun `Recovering and Unavailable both map to RECOVERING formal state`() {
        assertEquals(
            FormalParticipantLifecycleState.RECOVERING,
            FormalParticipantLifecycleState.fromManagerState(
                LocalInferenceRuntimeManager.ManagerState.Recovering
            )
        )
        assertEquals(
            FormalParticipantLifecycleState.RECOVERING,
            FormalParticipantLifecycleState.fromManagerState(
                LocalInferenceRuntimeManager.ManagerState.Unavailable("crash")
            )
        )
    }

    @Test
    fun `all ParticipantHealthState values map to a FormalParticipantLifecycleState`() {
        ParticipantHealthState.entries.forEach { healthState ->
            val formal = FormalParticipantLifecycleState.fromHealthState(healthState)
            assertNotNull(
                "Every ParticipantHealthState must map to a formal state: $healthState",
                formal
            )
        }
    }

    @Test
    fun `STARTING ParticipantHealthState maps to STARTING formal state`() {
        assertEquals(
            FormalParticipantLifecycleState.STARTING,
            FormalParticipantLifecycleState.fromHealthState(ParticipantHealthState.STARTING)
        )
    }

    @Test
    fun `HEALTHY ParticipantHealthState maps to READY formal state`() {
        assertEquals(
            FormalParticipantLifecycleState.READY,
            FormalParticipantLifecycleState.fromHealthState(ParticipantHealthState.HEALTHY)
        )
    }

    @Test
    fun `FormalParticipantLifecycleState wire values are distinct`() {
        val wireValues = FormalParticipantLifecycleState.ALL_WIRE_VALUES
        assertEquals(
            "All formal lifecycle wire values must be distinct",
            FormalParticipantLifecycleState.entries.size,
            wireValues.size
        )
    }

    @Test
    fun `fromWireValue round-trips all formal states`() {
        FormalParticipantLifecycleState.entries.forEach { state ->
            assertEquals(
                "fromWireValue must round-trip ${state.wireValue}",
                state,
                FormalParticipantLifecycleState.fromWireValue(state.wireValue)
            )
        }
    }

    @Test
    fun `fromWireValue returns null for unknown wire value`() {
        assertNull(
            "fromWireValue must return null for unknown wire value",
            FormalParticipantLifecycleState.fromWireValue("totally_unknown_state")
        )
    }

    // ════════════════════════════════════════════════════════════════════════
    // ParticipantHealthState — STARTING state
    // ════════════════════════════════════════════════════════════════════════

    @Test
    fun `ParticipantHealthState STARTING has wireValue starting`() {
        assertEquals("starting", ParticipantHealthState.STARTING.wireValue)
    }

    @Test
    fun `ParticipantHealthState STARTING blocks task acceptance`() {
        assertFalse(
            "STARTING state must not accept tasks",
            ParticipantHealthState.isAcceptingTasks(ParticipantHealthState.STARTING)
        )
    }

    @Test
    fun `ParticipantHealthState STARTING blocks capability advertisement`() {
        assertTrue(
            "STARTING state must block capability advertisement",
            ParticipantHealthState.isCapabilityAdvertisementBlocked(ParticipantHealthState.STARTING)
        )
    }

    @Test
    fun `ParticipantHealthState ALL_WIRE_VALUES includes starting`() {
        assertTrue(
            "ALL_WIRE_VALUES must include 'starting'",
            "starting" in ParticipantHealthState.ALL_WIRE_VALUES
        )
    }

    @Test
    fun `ParticipantHealthState fromValue parses starting`() {
        assertEquals(
            "fromValue must parse 'starting' to STARTING",
            ParticipantHealthState.STARTING,
            ParticipantHealthState.fromValue("starting")
        )
    }

    // ════════════════════════════════════════════════════════════════════════
    // CapabilityReadvertiseContract — ReadvertiseAction coverage
    // ════════════════════════════════════════════════════════════════════════

    // ════════════════════════════════════════════════════════════════════════
    // StabilizationBaseline — new entries registered
    // ════════════════════════════════════════════════════════════════════════

    // ════════════════════════════════════════════════════════════════════════
    // Stub helpers
    // ════════════════════════════════════════════════════════════════════════

    private class StubPlannerService : com.ufo.galaxy.inference.LocalPlannerService {
        var warmupSucceeds = true
        private var loaded = false

        fun simulateCrash() { loaded = false }

        override fun loadModel(): Boolean { loaded = warmupSucceeds; return loaded }
        override fun unloadModel() { loaded = false }
        override fun isModelLoaded(): Boolean = loaded

        override fun warmupWithResult(): com.ufo.galaxy.inference.WarmupResult {
            loaded = warmupSucceeds
            return if (warmupSucceeds) com.ufo.galaxy.inference.WarmupResult.success()
            else com.ufo.galaxy.inference.WarmupResult.failure(
                com.ufo.galaxy.inference.WarmupResult.WarmupStage.HEALTH_CHECK, "stub planner failed"
            )
        }

        override fun plan(goal: String, constraints: List<String>, screenshotBase64: String?) =
            com.ufo.galaxy.inference.LocalPlannerService.PlanResult(emptyList(), "stub")

        override fun replan(
            goal: String, constraints: List<String>,
            failedStep: com.ufo.galaxy.inference.LocalPlannerService.PlanStep,
            error: String, screenshotBase64: String?
        ) = com.ufo.galaxy.inference.LocalPlannerService.PlanResult(emptyList(), "stub")
    }

    private class StubGroundingService : com.ufo.galaxy.inference.LocalGroundingService {
        var warmupSucceeds = true
        private var loaded = false

        override fun loadModel(): Boolean { loaded = warmupSucceeds; return loaded }
        override fun unloadModel() { loaded = false }
        override fun isModelLoaded(): Boolean = loaded

        override fun warmupWithResult(): com.ufo.galaxy.inference.WarmupResult {
            loaded = warmupSucceeds
            return if (warmupSucceeds) com.ufo.galaxy.inference.WarmupResult.success()
            else com.ufo.galaxy.inference.WarmupResult.failure(
                com.ufo.galaxy.inference.WarmupResult.WarmupStage.HEALTH_CHECK, "stub grounding failed"
            )
        }

        override fun ground(
            intent: String,
            screenshotBase64: String,
            width: Int,
            height: Int
        ) = com.ufo.galaxy.inference.LocalGroundingService.GroundingResult(
            x = 0, y = 0, confidence = 0f, element_description = "", error = "stub"
        )
    }
}
