package com.wangzan101.mika.cap.phone.a11y

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfInputWindowTest {
    @Test fun nodeAndGestureShareTheTailWithoutDelayingEither() {
        var now = 100L
        val window = SelfInputWindow { now }
        assertFalse(window.blocksConfirmation())
        window.during(0) {
            assertTrue(window.blocksConfirmation())
            now += 500
            window.during(0) { assertTrue(window.blocksTouch(0, now)) }
            now += 500
            assertTrue(window.blocksConfirmation())
        }
        now += SelfInputWindow.TAIL_MS - 1
        assertTrue(window.blocksConfirmation())
        val down = now++
        assertFalse(window.blocksConfirmation())
        assertTrue(window.blocksTouch(0, down))
        assertFalse(window.blocksTouch(0, now))
        assertFalse(window.blocksTouch(0, 99))
        assertFalse(window.blocksTouch(2, down))
    }

    @Test fun subsequentClicksExtendTheTailAndExceptionsReleaseIt() {
        var now = 100L
        val window = SelfInputWindow { now }
        window.during(0) {}
        now += 100
        runCatching { window.during(0) { error("interrupted click") } }
        now += SelfInputWindow.TAIL_MS - 1
        assertTrue(window.blocksConfirmation())
        now++
        assertFalse(window.blocksConfirmation())
    }

    @Test fun virtualScreenLeavesMainScreenUsersFreeToConfirm() {
        val window = SelfInputWindow { 100L }
        window.during(9) {
            assertFalse(window.blocksConfirmation())
            assertFalse(window.blocksTouch(0, 100))
        }
        assertFalse(window.blocksConfirmation())
    }
}
