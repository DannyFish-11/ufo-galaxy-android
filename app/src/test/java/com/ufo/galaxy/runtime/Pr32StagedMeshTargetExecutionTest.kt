package com.ufo.galaxy.runtime

import com.ufo.galaxy.observability.GalaxyLogger
import com.ufo.galaxy.protocol.GoalExecutionPayload
import com.ufo.galaxy.protocol.GoalResultPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * 对仍在使用的 [RolloutControlSnapshot]、[GalaxyLogger] 的检查。
 *
 * 原来这里还测一批只有测试在用、从没进过安装包的契约类，它们已随代码删除。
 */
class Pr32StagedMeshTargetExecutionTest {

    // ── Test helpers ──────────────────────────────────────────────────────────

    // ── GalaxyLogger — TAG_STAGED_MESH ────────────────────────────────────────

    @Test
    fun `TAG_STAGED_MESH value is GALAXY STAGED MESH`() {
        assertEquals("GALAXY:STAGED:MESH", GalaxyLogger.TAG_STAGED_MESH)
    }

    @Test
    fun `TAG_STAGED_MESH is distinct from TAG_TASK_EXEC`() {
        assertFalse(GalaxyLogger.TAG_STAGED_MESH == GalaxyLogger.TAG_TASK_EXEC)
    }

    @Test
    fun `TAG_STAGED_MESH is distinct from TAG_ROLLOUT_CONTROL`() {
        assertFalse(GalaxyLogger.TAG_STAGED_MESH == GalaxyLogger.TAG_ROLLOUT_CONTROL)
    }

    @Test
    fun `TAG_STAGED_MESH is distinct from TAG_KILL_SWITCH`() {
        assertFalse(GalaxyLogger.TAG_STAGED_MESH == GalaxyLogger.TAG_KILL_SWITCH)
    }

}
