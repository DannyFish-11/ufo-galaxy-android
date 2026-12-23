package com.ufo.galaxy.runtime

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 对仍在使用的 [CanonicalDispatchChain]、[RolloutControlSnapshot] 的检查。
 *
 * 原来这里还测一批只有测试在用、从没进过安装包的契约类，它们已随代码删除。
 */
class Pr41AndroidContractFinalizationTest {

    // ─────────────────────────────────────────────────────────────────────────
    // CanonicalDispatchChain — resolveContractFinalizedPaths
    // ─────────────────────────────────────────────────────────────────────────

    private val inactiveRollout = RolloutControlSnapshot(
        crossDeviceAllowed = false,
        delegatedExecutionAllowed = false,
        fallbackToLocalAllowed = false,
        goalExecutionAllowed = false
    )

    @Test fun `COMPATIBILITY_PATH_MODE is DispatchPathMode COMPATIBILITY`() {
        assertEquals(DispatchPathMode.COMPATIBILITY, CanonicalDispatchChain.COMPATIBILITY_PATH_MODE)
    }

}
