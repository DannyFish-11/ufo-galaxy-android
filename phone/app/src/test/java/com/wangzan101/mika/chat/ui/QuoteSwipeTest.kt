package com.wangzan101.mika.chat.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuoteSwipeTest {
    @Test
    fun shortAndOppositeDragsStayIdle() {
        val swipe = QuoteSwipe(room = 200f)
        assertFalse(swipe.update(-90f, released = false))
        assertEquals(0f, swipe.progress, 0f)
        assertFalse(swipe.update(64f, released = true))
        assertFalse(swipe.shouldQuote)
    }

    @Test
    fun onlyFirstCrossingVibratesEvenWhenMovingBackAndForth() {
        val swipe = QuoteSwipe(room = 200f)
        assertEquals(60f, swipe.travelAtThreshold, 0f)
        assertFalse(swipe.update(44f, released = false))
        assertEquals(0.5f, swipe.progress, 0f)
        assertFalse(swipe.update(87f, released = false))
        assertTrue(swipe.update(88f, released = false))
        assertEquals(1f, swipe.progress, 0f)
        assertFalse(swipe.shouldQuote)
        assertFalse(swipe.update(94f, released = false))
        assertFalse(swipe.update(87f, released = false))
        assertTrue(swipe.progress < 1f)
        assertFalse(swipe.update(89f, released = true))
        assertTrue(swipe.shouldQuote)
    }

    @Test
    fun finalPositionDecidesAndNextGestureCanVibrateAgain() {
        val swipe = QuoteSwipe(room = 200f)
        assertTrue(swipe.update(180f, released = false))
        swipe.update(87f, released = true)
        assertFalse(swipe.shouldQuote)

        val next = QuoteSwipe(room = 200f)
        assertTrue(next.update(88f, released = true))
        assertTrue(next.shouldQuote)
    }

    @Test
    fun shortReplyLeavesRoomToReleaseButStillRequiresDeliberateDrag() {
        val short = QuoteSwipe(room = 52f)
        assertEquals(44f, short.travelAtThreshold, 0f)
        assertFalse(short.update(43f, released = false))
        short.update(44f, released = true)
        assertTrue(short.shouldQuote)
        val nearEdge = QuoteSwipe(room = 40f)
        assertEquals(36f, nearEdge.travelAtThreshold, 0f)
        assertFalse(nearEdge.update(35f, released = false))
        assertTrue(nearEdge.update(36f, released = true))
        assertTrue(nearEdge.shouldQuote)
    }
}
