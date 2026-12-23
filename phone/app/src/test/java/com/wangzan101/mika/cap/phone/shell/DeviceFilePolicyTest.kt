package com.wangzan101.mika.cap.phone.shell

import org.junit.Assert.*
import org.junit.Test

class DeviceFilePolicyTest {
    @Test fun onlyRegularFilesDirectlyInThisUsersDownloadCanBeListedSearchedOrOpened() {
        val policy = DeviceFilePolicy(10, true)
        assertEquals("/storage/emulated/10/Download", policy.root)
        assertTrue(policy.allows("report.pdf", true))
        assertFalse(policy.allows("WeChat", false))
        for (name in listOf("QQ/report.pdf", "../report.pdf", "..", "/sdcard/Download/report.pdf"))
            assertFalse(policy.allows(name, true))
        assertFalse(DeviceFilePolicy(10, false).allows("report.pdf", true))
    }

    @Test fun validDeviceFileNameRejectsTraversalSeparatorsControlsAndNullOrEmpty() {
        for (name in listOf(null, "", ".", "..", "a/b", "a\\b", "a\u0000b", "a\nb", "x".repeat(256)))
            assertFalse(name.toString(), validDeviceFileName(name))
        for (name in listOf("report.pdf", "照片 2026.jpg", "a".repeat(255)))
            assertTrue(name, validDeviceFileName(name))
    }

    @Test fun policyAcknowledgementFailsClosedOnOlderHelpersAndMismatches() {
        val session = "session"
        fun classify(protocol: Int? = 2, status: String? = "ok", ackSession: String? = session,
                     revision: Long? = 3, enabled: Boolean = true) = DeviceFilePolicySync.classify(
            protocol, status, ackSession, revision, expectedSession = session, expectedRevision = 3, enabled = enabled,
        )
        assertEquals(DeviceFilePolicySync.Synced, classify())
        // An older helper replies with protocol 1 (or omits it): never mistake it for a synced policy.
        assertEquals(DeviceFilePolicySync.Incompatible, classify(protocol = 1, status = "invalid"))
        assertEquals(DeviceFilePolicySync.Incompatible, classify(protocol = null, status = null))
        assertEquals(DeviceFilePolicySync.Unsynced, classify(status = "invalid"))
        assertEquals(DeviceFilePolicySync.Unsynced, classify(status = "stale_policy"))
        assertEquals(DeviceFilePolicySync.Unsynced, classify(ackSession = "other"))
        assertEquals(DeviceFilePolicySync.Unsynced, classify(revision = 2))
        assertEquals(DeviceFilePolicySync.Unsynced, classify(revision = null))
        assertEquals(DeviceFilePolicySync.Unsynced, classify(enabled = false))
    }
}
