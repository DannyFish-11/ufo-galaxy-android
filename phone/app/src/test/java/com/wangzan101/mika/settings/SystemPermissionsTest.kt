package com.wangzan101.mika.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemPermissionsTest {
    /** 只有用得到又没开的才算缺:功能没开时它要的权限不算,电池「已优化」能干活也不算。 */
    @Test
    fun onlyUsedAndOffCountsAsMissing() {
        assertTrue(PermissionRow(SystemPermission.Phone, PermissionLevel.Off, used = true).missing)
        assertFalse(PermissionRow(SystemPermission.Phone, PermissionLevel.Off, used = false).missing)
        assertFalse(PermissionRow(SystemPermission.Battery, PermissionLevel.Partly, used = true).missing)
        assertFalse(PermissionRow(SystemPermission.ExactAlarm, PermissionLevel.On, used = true).missing)
    }

    /** 干活一直要用的四项在上面一组,其余是功能用到时才要。 */
    @Test
    fun groups() {
        assertEquals(
            listOf(SystemPermission.Accessibility, SystemPermission.Notifications, SystemPermission.Battery, SystemPermission.ExactAlarm),
            SystemPermission.entries.filter { it.always },
        )
    }
}
