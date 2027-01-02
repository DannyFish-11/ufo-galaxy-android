package com.wangzan101.mika.cap.phonedata

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** 手机数据补授权的通用规则:看不见别的应用不算读到;厂商另加的权限按系统里有没有算;碰到 SecurityException 时不信「设过了」的记录。 */
class PhoneDataGrantTest {
    private val own = "com.wangzan101.mika"

    @Test fun appListWithOnlyMikaIsNotASuccessfulRead() {
        for (list in listOf(listOf(own), emptyList())) {
            try {
                requireOtherApps(list, own) { it }
                fail("a list with no app but Galaxy must not count as read: $list")
            } catch (_: SecurityException) {
            }
        }
    }

    @Test fun appListWithOtherAppsPassesThrough() {
        val list = listOf(own, "android", "com.android.systemui")
        assertEquals(list, requireOtherApps(list, own) { it })
    }

    @Test fun vendorPermissionsCountOnlyWhereTheSystemDefinesThem() {
        assertEquals(emptyList<String>(), Access.Apps.applicablePermissions { false })
        assertEquals(listOf(GET_INSTALLED_APPS), Access.Apps.applicablePermissions { it == GET_INSTALLED_APPS })
        // 读存储占用、使用时长也要看得见别的应用
        assertEquals(listOf(GET_INSTALLED_APPS), Access.Usage.applicablePermissions { true })
        // 原版权限不受影响
        assertEquals(Access.Contacts.permissions, Access.Contacts.applicablePermissions { false })
    }

    @Test fun appOpsAreSetOnceThenSkipped() {
        val first = grantCommands(own, 0, emptyList(), listOf("GET_USAGE_STATS"), opsApplied = false, recheck = false)
        assertEquals(listOf("appops set --user 0 $own GET_USAGE_STATS allow"), first)
        assertTrue(grantCommands(own, 0, emptyList(), listOf("GET_USAGE_STATS"), opsApplied = true, recheck = false).isEmpty())
    }

    /** 设过之后又被关掉:碰到 SecurityException 重试时(recheck)每一组的权限操作都要再设。 */
    @Test fun recheckReappliesEveryAppOpEvenIfRecordedAsApplied() {
        for (access in Access.entries.filter { it.appOps.isNotEmpty() }) {
            val cmds = grantCommands(own, 10, emptyList(), access.appOps, opsApplied = true, recheck = true)
            assertEquals(access.appOps.map { "appops set --user 10 $own $it allow" }, cmds)
        }
    }

    @Test fun missingRuntimePermissionsAreGrantedEveryTime() {
        val cmds = grantCommands(own, 0, listOf(GET_INSTALLED_APPS), emptyList(), opsApplied = true, recheck = false)
        assertEquals(listOf("pm grant --user 0 $own $GET_INSTALLED_APPS"), cmds)
        assertTrue(grantCommands(own, 0, emptyList(), emptyList(), opsApplied = false, recheck = true).isEmpty())
    }
}
