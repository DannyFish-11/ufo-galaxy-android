package com.wangzan101.mika.device

import android.view.Display
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 主屏亮没亮看主屏自己的状态;读不到才退回「任意显示组醒着」。 */
class MainScreenTest {
    @Test fun mainDisplayOffWinsOverAnotherAwakeGroup() {
        // 虚拟屏/副屏那一组醒着:isInteractive 为 true,主屏其实灭着(含息屏显示)
        for (state in listOf(Display.STATE_OFF, Display.STATE_DOZE, Display.STATE_DOZE_SUSPEND)) {
            assertFalse("state $state", MainScreen.isOn(state) { true })
        }
    }

    @Test fun mainDisplayOnStatesCountAsOn() {
        for (state in listOf(Display.STATE_ON, Display.STATE_VR, Display.STATE_ON_SUSPEND)) {
            assertTrue("state $state", MainScreen.isOn(state) { false })
        }
    }

    @Test fun unreadableStateFallsBackToInteractive() {
        for (state in listOf(null, Display.STATE_UNKNOWN)) {
            assertTrue(MainScreen.isOn(state) { true })
            assertFalse(MainScreen.isOn(state) { false })
        }
    }

    @Test fun interactiveIsOnlyReadWhenNeeded() {
        var reads = 0
        MainScreen.isOn(Display.STATE_ON) { reads++; false }
        MainScreen.isOn(Display.STATE_OFF) { reads++; true }
        assertEquals(0, reads)
    }
}
