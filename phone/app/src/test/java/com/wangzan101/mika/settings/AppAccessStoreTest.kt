package com.wangzan101.mika.settings

import com.wangzan101.mika.core.device.access.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AppAccessStoreTest {
    @get:Rule val temp = TemporaryFolder()
    private fun file() = java.io.File(temp.root, "access.json")

    @Test fun newAppsAreAllowedAndBlockingPersists() {
        val store = AppAccessStore(file())
        assertNull(store.current().denial("new.bank"))
        store.setBlocked("new.bank", true)
        assertEquals("app_blocked", store.current().denial("new.bank")?.code)
        assertEquals(store.current().blocked, AppAccessStore(file()).current().blocked)
    }

    /** 旧版本存过 AI 分类:读时忽略,禁用名单照样读出来。 */
    @Test fun oldFileWithClassificationsStillLoads() {
        file().writeText("""{"version":1,"blocked":["a"],"shareAllowed":[],"classifications":{"a":{"category":"Finance","reason":"","manual":false}}}""")
        val store = AppAccessStore(file())
        assertTrue(store.current().available)
        assertEquals(setOf("a"), store.current().blocked)
    }

    @Test fun sharingDoesNotUnblockAndReblockingClearsGrant() {
        val store = AppAccessStore(file())
        store.setBlocked("app", true)
        store.setShareAllowed("app", true)
        assertTrue(store.current().canShare("app"))
        assertNotNull(store.current().denial("app"))
        assertTrue(AppAccessStore(file()).current().canShare("app"))
        store.setShareAllowed("app", false)
        assertFalse(store.current().canShare("app"))
        store.setBlocked("app", false)
        assertNull(store.current().denial("app"))
        store.setBlocked("app", true)
        assertFalse(store.current().canShare("app"))
    }

    @Test fun corruptFileFallsBackToAllowingAndShowsResetOnThePage() {
        file().writeText("{bad")
        val store = AppAccessStore(file())
        assertFalse(store.current().available)
        assertNull(store.current().denial("app"))
        store.reset()
        assertTrue(store.current().available)
    }

    @Test fun livePolicyReferenceSeesChangesAndUnknownTargetIsSeparate() {
        val store = AppAccessStore(file())
        val policy: AppAccessPolicy = store
        assertNull(policy.current().denial("app"))
        store.setBlocked("app", true)
        assertEquals("app_blocked", policy.current().denial("app")?.code)
        assertEquals("app_access_unverified", policy.current().denial(null)?.code)
        assertEquals(setOf("app"), policy.current().blocked)
    }
}
