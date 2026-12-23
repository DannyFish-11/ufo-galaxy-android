package com.wangzan101.mika.core.run

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RunProvenanceOwnerTest {
    // 子任务跟着派它的主任务走:机主任务派的算机主任务,群聊或电脑交来的派的不算
    @Test fun childFollowsItsParent() {
        assertTrue(RunProvenance(RunOrigin.Child, Attendance.Unattended, ownerParent = true).ownerTask)
        assertFalse(RunProvenance(RunOrigin.Child, Attendance.Unattended, ownerParent = false).ownerTask)
        assertFalse(RunProvenance(RunOrigin.Child, Attendance.Unattended, groupChat = true, ownerParent = true).ownerTask)
    }
}
