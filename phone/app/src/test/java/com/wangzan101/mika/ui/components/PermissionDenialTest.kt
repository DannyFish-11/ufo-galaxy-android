package com.wangzan101.mika.ui.components

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionDenialTest {
    private val single = PermissionDenial("p", "k", "android.permission.CAMERA")
    private val pair = PermissionDenial("p", "k", "a", "b")

    /** 没被拒过（首次、或上次的结果没记成拒绝）：rationale 为 false 也照常弹系统框，不去设置页。 */
    @Test fun neverDeniedIsNotBlockedEvenWithoutRationale() {
        assertFalse(single.isBlocked(denied = false) { false })
    }

    /** 拒过、系统不再要求解释：系统不会再弹框，只能去 App 信息页。 */
    @Test fun deniedWithoutRationaleIsBlocked() {
        assertTrue(single.isBlocked(denied = true) { false })
    }

    /** 拒过、但系统还要求解释（拒了一次）：还能再问，不算被挡。 */
    @Test fun deniedWithRationaleCanStillAsk() {
        assertFalse(single.isBlocked(denied = true) { true })
    }

    /** 一组权限里只要有一项还能再问，就还弹系统框。 */
    @Test fun anyPermissionThatCanStillBeAskedUnblocks() {
        assertFalse(pair.isBlocked(denied = true) { it == "b" })
        assertTrue(pair.isBlocked(denied = true) { false })
    }
}
