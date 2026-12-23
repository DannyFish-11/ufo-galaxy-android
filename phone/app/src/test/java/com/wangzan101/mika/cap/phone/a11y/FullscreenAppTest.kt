package com.wangzan101.mika.cap.phone.a11y

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FullscreenAppTest {
    @Test fun fullscreenNeedsHiddenStatusBarAndAFullWidthForegroundApp() {
        val full = AppBounds(0, 0, 1080, 2400)
        assertTrue(FullscreenApp.matches(1080, 2400, false, full))
        assertFalse(FullscreenApp.matches(1080, 2400, true, full))
        assertFalse(FullscreenApp.matches(1080, 2400, null, full))
        assertFalse(FullscreenApp.matches(1080, 2400, false, null))
        assertFalse(FullscreenApp.matches(1080, 2400, false, AppBounds(0, 0, 540, 2400)))
        assertFalse(FullscreenApp.matches(1080, 2400, false, AppBounds(0, 0, 1080, 1200)))
        assertFalse(FullscreenApp.matches(1080, 2400, false, AppBounds(0, 90, 1080, 2400)))
        assertTrue(FullscreenApp.matches(1080, 2400, false, AppBounds(0, 0, 1080, 2300), 100))
    }

    @Test fun fullscreenAllowsLandscapeNavigationBarsAndDisplayCutouts() {
        val landscape = AppBounds(0, 0, 2300, 1080)
        assertFalse(FullscreenApp.matches(2400, 1080, false, landscape))
        assertTrue(FullscreenApp.matches(2400, 1080, false, landscape, rightInset = 100))
        val cutout = AppBounds(80, 0, 2400, 1080)
        assertTrue(FullscreenApp.matches(2400, 1080, false, cutout, leftInset = 80))
        assertFalse(FullscreenApp.matches(2400, 1080, true, cutout, leftInset = 80))
    }
}
