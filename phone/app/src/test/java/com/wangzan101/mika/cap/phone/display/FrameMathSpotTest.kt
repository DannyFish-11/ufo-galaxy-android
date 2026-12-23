package com.wangzan101.mika.cap.phone.display

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameMathSpotTest {
    private val w = 320
    private val h = 360

    /** 白底;[filled] 时正中有一个 8×8 的深绿方块(缩进预览帧后的一个勾上的复选框)。 */
    private fun frame(filled: Boolean): (Int, Int) -> Int {
        val px = IntArray(w * h) { 0xFFFFFFFF.toInt() }
        if (filled) for (y in 176 until 184) for (x in 156 until 164) px[y * w + x] = 0xFF107C10.toInt()
        return { x, y -> px[y.coerceIn(0, h - 1) * w + x.coerceIn(0, w - 1)] }
    }

    @Test fun spotIsCentredOnThePoint() {
        val s = FrameMath.spot(w, h, frame(filled = true), 160, 180)
        assertEquals(FrameMath.SPOT_SAMPLES * FrameMath.SPOT_SAMPLES, s.size)
        // 点从方块里铺到方块外:中心是深色,角上是白色
        assertTrue("${s[12]}", s[12] < 100)
        assertTrue("${s[0]}", s[0] > 200)
        assertTrue("${s[24]}", s[24] > 200)
    }

    // 整屏粗格子要 3 格都变了才算:一个复选框只动 1 格,粗格子认不出;点的那一小块认得出
    @Test fun aSmallSolidChangeIsSeenByTheSpotButNotByTheGrid() {
        val before = frame(filled = false)
        val after = frame(filled = true)
        assertFalse(FrameMath.differs(FrameMath.lumaGrid(w, h, before), FrameMath.lumaGrid(w, h, after)))
        assertTrue(FrameMath.spotDiffers(FrameMath.spot(w, h, before, 160, 180), FrameMath.spot(w, h, after, 160, 180)))
    }

    @Test fun anUntouchedSpotDoesNotDiffer() {
        assertFalse(FrameMath.spotDiffers(FrameMath.spot(w, h, frame(false), 40, 40), FrameMath.spot(w, h, frame(true), 40, 40)))
        assertFalse(FrameMath.spotDiffers(null, FrameMath.spot(w, h, frame(true), 160, 180)))
    }

    // 两次取样都要和动作前不同、彼此又一样:勾上后一直在的算,光标一闪一闪的不算
    @Test fun settledNeedsBothSamplesChangedAndAlike() {
        val before = FrameMath.spot(w, h, frame(filled = false), 160, 180)
        val on = FrameMath.spot(w, h, frame(filled = true), 160, 180)
        val off = FrameMath.spot(w, h, frame(filled = false), 160, 180)
        assertTrue(FrameMath.spotSettled(before, on, on))
        assertFalse(FrameMath.spotSettled(before, on, off))
        assertFalse(FrameMath.spotSettled(before, off, on))
        assertFalse(FrameMath.spotSettled(before, off, off))
        assertFalse(FrameMath.spotSettled(null, on, on))
    }
}
