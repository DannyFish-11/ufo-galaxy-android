package com.wangzan101.mika.chat.ui

import android.view.MotionEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 小窗上的手势按顺序变成虚拟屏的触摸事件流:点击、拖动、双指各是一串完整的按下到抬起。 */
class StreamTouchTrackerTest {
    private val w = 1000
    private val h = 2000
    private fun tracker() = StreamTouchTracker(touchSlop = 10f, controlVersion = 1)
    private fun actions(packets: List<TouchEventPacket>) = packets.map { it.action and MotionEvent.ACTION_MASK }

    @Test fun aQuickTapIsOneDeferredDownAndUp() {
        val t = tracker()
        t.onDown(1, 100f, 200f, w, h, downTimeMs = 0)
        // 抬手前的细小漂移不算移动
        assertTrue(t.onPointerEvent(listOf(PointerSample(1, 103f, 201f, pressed = true)), w, h, 10).isEmpty())
        val up = t.onPointerEvent(listOf(PointerSample(1, 104f, 202f, pressed = false)), w, h, 20).single()
        assertEquals(MotionEvent.ACTION_UP, up.action)
        assertTrue(up.isDeferredTap)
        assertEquals(0.1f, up.normXs.single(), 1e-4f)
        assertEquals(0.1f, up.normYs.single(), 1e-4f)
    }

    @Test fun aDragSendsDownAtTheStartThenMovesThenUp() {
        val t = tracker()
        t.onDown(1, 100f, 200f, w, h, downTimeMs = 0)
        val start = t.onPointerEvent(listOf(PointerSample(1, 100f, 260f, pressed = true)), w, h, 16)
        assertEquals(listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE), actions(start))
        assertEquals(0.1f, start[0].normYs.single(), 1e-4f)
        assertEquals(0.13f, start[1].normYs.single(), 1e-4f)
        assertEquals(listOf(MotionEvent.ACTION_MOVE), actions(t.onPointerEvent(listOf(PointerSample(1, 100f, 400f, pressed = true)), w, h, 32)))
        val end = t.onPointerEvent(listOf(PointerSample(1, 100f, 400f, pressed = false)), w, h, 48)
        assertEquals(listOf(MotionEvent.ACTION_UP), actions(end))
        assertTrue(end.single().movedBeyondSlop)
    }

    @Test fun aSecondFingerIsAPointerDownAndLiftsInOrder() {
        val t = tracker()
        t.onDown(1, 100f, 200f, w, h, downTimeMs = 0)
        val second = t.onPointerEvent(
            listOf(PointerSample(1, 100f, 200f, pressed = true), PointerSample(2, 500f, 900f, pressed = true)), w, h, 16)
        assertEquals(listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN), actions(second))
        assertEquals(2, second[1].pointerIds.size)
        assertEquals(1, second[1].action shr MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        val lift = t.onPointerEvent(
            listOf(PointerSample(1, 100f, 200f, pressed = true), PointerSample(2, 500f, 900f, pressed = false)), w, h, 32)
        assertEquals(listOf(MotionEvent.ACTION_POINTER_UP), actions(lift))
        assertEquals(listOf(MotionEvent.ACTION_UP), actions(t.onPointerEvent(listOf(PointerSample(1, 100f, 200f, pressed = false)), w, h, 48)))
    }

    @Test fun cancellingAStartedGestureSendsCancel() {
        val t = tracker()
        t.onDown(1, 100f, 200f, w, h, downTimeMs = 0)
        t.onPointerEvent(listOf(PointerSample(1, 100f, 300f, pressed = true)), w, h, 16)
        assertEquals(MotionEvent.ACTION_CANCEL, t.cancelRemaining(20)!!.action)
        assertTrue(!t.hasActivePointers)
    }
}
