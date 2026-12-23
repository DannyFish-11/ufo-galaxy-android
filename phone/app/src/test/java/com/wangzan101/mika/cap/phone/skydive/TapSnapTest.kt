package com.wangzan101.mika.cap.phone.skydive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TapSnapTest {
    private val a = TapSnap.Box(100, 100, 200, 200)
    private val b = TapSnap.Box(300, 100, 400, 200)

    /** 点在控件里照原样;点在空白、半径内有控件就靠到最近那个的中心;附近没有就不动。 */
    @Test fun snapsOnlyFromEmptySpaceToTheNearestTargetWithinRadius() {
        assertNull(TapSnap.snap(150, 150, listOf(a, b), 72))
        assertEquals(150 to 150, TapSnap.snap(220, 150, listOf(a, b), 72))
        assertEquals(350 to 150, TapSnap.snap(280, 150, listOf(a, b), 72))
        assertNull(TapSnap.snap(250, 400, listOf(a, b), 72))
        assertNull(TapSnap.snap(10, 10, emptyList(), 72))
    }
}
