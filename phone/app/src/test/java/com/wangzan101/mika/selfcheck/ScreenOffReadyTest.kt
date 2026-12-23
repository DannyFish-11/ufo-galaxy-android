package com.wangzan101.mika.selfcheck

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenOffReadyTest {
    @Test fun noCredentialNeedsOnlyTheMainScreenOff() {
        assertTrue(screenOffReady(screenOn = false, secure = false, deviceLocked = false))
    }

    @Test fun secureDeviceMustActuallyLock() {
        assertFalse(screenOffReady(screenOn = false, secure = true, deviceLocked = false))
        assertTrue(screenOffReady(screenOn = false, secure = true, deviceLocked = true))
    }

    @Test fun mainScreenOnAlwaysBlocksOrInterruptsTheCheck() {
        for (secure in listOf(false, true)) for (locked in listOf(false, true)) {
            assertFalse(screenOffReady(screenOn = true, secure = secure, deviceLocked = locked))
        }
    }
}
