package com.ufo.galaxy.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 对仍在使用的 [CanonicalDispatchChain]、[RolloutControlSnapshot] 的检查。
 *
 * 原来这里还测一批只有测试在用、从没进过安装包的契约类，它们已随代码删除。
 */
class Pr40AndroidMediaTransportTaskLifecycleConvergenceTest {

    // ─────────────────────────────────────────────────────────────────────────
    // CanonicalDispatchChain — resolveTransportAdaptedPaths (PR-40)
    // ─────────────────────────────────────────────────────────────────────────

    @Test fun `CROSS_DEVICE_PATH_MODES has exactly three elements`() {
        assertEquals(3, CanonicalDispatchChain.CROSS_DEVICE_PATH_MODES.size)
    }

    @Test fun `CROSS_DEVICE_PATH_MODES contains CANONICAL`() {
        assertTrue(CanonicalDispatchChain.CROSS_DEVICE_PATH_MODES.contains(DispatchPathMode.CANONICAL))
    }

    @Test fun `CROSS_DEVICE_PATH_MODES contains STAGED_MESH`() {
        assertTrue(CanonicalDispatchChain.CROSS_DEVICE_PATH_MODES.contains(DispatchPathMode.STAGED_MESH))
    }

    @Test fun `CROSS_DEVICE_PATH_MODES contains DELEGATED`() {
        assertTrue(CanonicalDispatchChain.CROSS_DEVICE_PATH_MODES.contains(DispatchPathMode.DELEGATED))
    }

    @Test fun `CROSS_DEVICE_PATH_MODES does not contain LOCAL`() {
        assertFalse(CanonicalDispatchChain.CROSS_DEVICE_PATH_MODES.contains(DispatchPathMode.LOCAL))
    }

    @Test fun `CROSS_DEVICE_PATH_MODES does not contain FALLBACK`() {
        assertFalse(CanonicalDispatchChain.CROSS_DEVICE_PATH_MODES.contains(DispatchPathMode.FALLBACK))
    }

    @Test fun `CROSS_DEVICE_PATH_MODES does not contain COMPATIBILITY`() {
        assertFalse(CanonicalDispatchChain.CROSS_DEVICE_PATH_MODES.contains(DispatchPathMode.COMPATIBILITY))
    }

}
